package com.kingzcheung.xime.plugin.ws

import android.content.Context
import com.kingzcheung.xime.plugin.core.js.ws.WsHostListener
import okhttp3.Response
import okhttp3.WebSocket
import okio.ByteString.Companion.toByteString
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import java.io.IOException

/**
 * 连接生命周期回归：终态回调必须清空 socket，且只认当前连接的回调。
 *
 * 回归背景：`webSocket` 原先只在 [WsHostApiImpl.close] 里置空，`onFailure`/`onClosed` 只改 state。
 * 于是一次传输层失败之后，下一次 `connect` 会命中"Already connected, reusing"而复用一个**死连接**：
 * 不再有 onOpen，插件状态机永远停在未就绪（音频只能进 prebuffer，最终无结果）。
 *
 * OkHttp 的 [WebSocketListener] 只能由真实连接触发，这里用反射取出 `wsListener` 与注入
 * `webSocket`/`listener` 字段直接驱动回调（无需真实网络）。
 */
class WsHostApiImplTest {

    private fun newApi() = WsHostApiImpl(mock<Context>(), "com.kingzcheung.xime.test")

    private fun field(name: String) =
        WsHostApiImpl::class.java.getDeclaredField(name).apply { isAccessible = true }

    private fun setSocket(api: WsHostApiImpl, socket: WebSocket?) = field("webSocket").set(api, socket)

    private fun socketOf(api: WsHostApiImpl): WebSocket? = field("webSocket").get(api) as WebSocket?

    private fun setListener(api: WsHostApiImpl, listener: WsHostListener?) =
        field("listener").set(api, listener)

    private fun wsListenerOf(api: WsHostApiImpl): WebSocketListener =
        field("wsListener").get(api) as WebSocketListener

    @Test
    fun `连接失败后应清空 socket 并通知监听器`() {
        val api = newApi()
        val socket = mock<WebSocket>()
        val listener = mock<WsHostListener>()
        setSocket(api, socket)
        setListener(api, listener)

        wsListenerOf(api).onFailure(socket, IOException("boom"), null)

        assertNull("失败后必须清空 socket，否则下次 connect 会复用死连接", socketOf(api))
        assertEquals("失败后状态应为已关闭", 3, api.getState())
        verify(listener).onError("boom")
    }

    @Test
    fun `服务端关闭后应清空 socket 并通知监听器`() {
        val api = newApi()
        val socket = mock<WebSocket>()
        val listener = mock<WsHostListener>()
        setSocket(api, socket)
        setListener(api, listener)

        wsListenerOf(api).onClosed(socket, 1000, "bye")

        assertNull("关闭后必须清空 socket，否则下次 connect 会复用死连接", socketOf(api))
        assertEquals("关闭后状态应为已关闭", 3, api.getState())
        verify(listener).onClose()
    }

    @Test
    fun `旧连接 open text binary 不得交付到新监听器或更改状态`() {
        val api = newApi()
        val old = mock<WebSocket>()
        val fresh = mock<WebSocket>()
        val listener = mock<WsHostListener>()
        setSocket(api, fresh)
        setListener(api, listener)
        val state = api.getState()
        val callbacks = wsListenerOf(api)

        callbacks.onOpen(old, mock<Response>())
        callbacks.onMessage(old, "stale")
        callbacks.onMessage(old, byteArrayOf(1, 2).toByteString())

        assertSame(fresh, socketOf(api))
        assertEquals("旧 open 不得将新连接提前置为 open", state, api.getState())
        verifyNoInteractions(listener)
    }

    @Test
    fun `当前连接 open text binary 仍交付自己的监听器`() {
        val api = newApi()
        val socket = mock<WebSocket>()
        val listener = mock<WsHostListener>()
        setSocket(api, socket)
        setListener(api, listener)
        val callbacks = wsListenerOf(api)

        callbacks.onOpen(socket, mock<Response>())
        callbacks.onMessage(socket, "current")
        callbacks.onMessage(socket, byteArrayOf(1, 2).toByteString())

        assertEquals(2, api.getState())
        verify(listener).onOpen()
        verify(listener).onMessage("current")
        verify(listener).onBinary(org.mockito.kotlin.argThat { contentEquals(byteArrayOf(1, 2)) })
    }

    @Test
    fun `markClosed 原子捕获终态监听器并且后续替换不改变归属`() {
        val api = newApi()
        val old = mock<WebSocket>()
        val oldListener = mock<WsHostListener>()
        val freshListener = mock<WsHostListener>()
        setSocket(api, old)
        setListener(api, oldListener)
        val markClosed = WsHostApiImpl::class.java.getDeclaredMethod("markClosed", WebSocket::class.java)
            .apply { isAccessible = true }

        val target = markClosed.invoke(api, old) as WsHostListener
        setSocket(api, mock())
        setListener(api, freshListener)
        target.onClose()
        target.onError("old failure")

        assertSame("终态必须持有旧监听器而不是解锁后再读共享字段", oldListener, target)
        verify(oldListener).onClose()
        verify(oldListener).onError("old failure")
        verifyNoInteractions(freshListener)
    }

    @Test
    fun `旧连接的迟到回调不得清掉新连接`() {
        val api = newApi()
        val old = mock<WebSocket>()
        val fresh = mock<WebSocket>()
        val listener = mock<WsHostListener>()
        setSocket(api, old)
        val wsListener = wsListenerOf(api)

        // 新会话已建立（旧连接的 close 回调此刻才迟到）
        setSocket(api, fresh)
        setListener(api, listener)

        wsListener.onClosed(old, 1000, "bye")

        assertSame("旧连接的迟到回调不得清掉新连接", fresh, socketOf(api))
        verifyNoInteractions(listener)
    }
}
