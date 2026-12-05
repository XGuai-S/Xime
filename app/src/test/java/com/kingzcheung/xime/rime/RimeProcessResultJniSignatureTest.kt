package com.kingzcheung.xime.rime

import com.kingzcheung.xime.RepoFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * 守住 Rime JNI 数据对象的 JVM 构造签名。
 *
 * **为什么必须有这条测试**：`app/src/main/jni/librime_jni/rime_jni.cc` 里用
 * `GetMethodID(cls, "<init>", "(ZLjava/lang/String;...II)V")` 拿的是**写死的**签名。
 * 一旦 Kotlin 侧字段增删/换序/换类型而 C++ 没跟着改，`GetMethodID` 返回 null，
 * 之后每次 `NewObject` 都会触发原生 abort（SIGABRT）——logcat 里没有任何 Java 栈，
 * 只在 `dumpsys activity exit-info` 里看到 `reason=SIGNALED status=6`，
 * 用户侧表现就是「一打字就闪退」。
 *
 * 3.11.37 因为给这个类加了一个 `stale: Boolean` 字段真实崩过一次（连续 5 次 SIGABRT）。
 * 这条测试实时解析 C++ 源码中的签名，并与 Kotlin 反射得到的构造签名对账；任一侧单独漂移都会直接失败。
 */
class RimeProcessResultJniSignatureTest {

    /** 本测试直接读取 native 源码，避免 Kotlin/测试副本同时正确但 C++ 已漂移。 */
    private val nativeSource by lazy {
        RepoFiles.file("src/main/jni/librime_jni/rime_jni.cc").readText()
    }

    private fun descriptorOf(type: Class<*>): String = when {
        type == java.lang.Boolean.TYPE -> "Z"
        type == java.lang.Integer.TYPE -> "I"
        type == java.lang.Long.TYPE -> "J"
        type == java.lang.Character.TYPE -> "C"
        type == java.lang.Byte.TYPE -> "B"
        type == java.lang.Short.TYPE -> "S"
        type == java.lang.Float.TYPE -> "F"
        type == java.lang.Double.TYPE -> "D"
        type.isArray -> type.name.replace('.', '/') // [Lcom/x/Y; / [I 已是 JVM 形式
        else -> "L" + type.name.replace('.', '/') + ";"
    }

    private fun nativeConstructorSignature(classField: String, ctorField: String): String {
        val pattern = Regex(
            """(?s)${Regex.escape(ctorField)}\s*=\s*env->GetMethodID\s*\(\s*${Regex.escape(classField)}\s*,\s*"<init>"\s*,\s*"([^"]+)"\s*\)"""
        )
        return pattern.find(nativeSource)?.groupValues?.get(1)
            ?: throw AssertionError("rime_jni.cc 中找不到 $ctorField 的 GetMethodID 签名")
    }

    private fun kotlinConstructorSignature(type: Class<*>, parameterCount: Int): String {
        val constructor = type.constructors.firstOrNull { it.parameterCount == parameterCount }
            ?: throw AssertionError("${type.simpleName} 缺少 $parameterCount 参构造器")
        val parameters = constructor.parameterTypes.joinToString("") { descriptorOf(it) }
        return "($parameters)V"
    }

    @Test
    fun `构造签名必须与 JNI 硬编码签名一致`() {
        val ctor = RimeProcessResult::class.java.constructors
            .firstOrNull { it.parameterCount == 12 }
        assertNotNull(
            "找不到 12 参构造器：字段被增删了？必须同步改 rime_jni.cc 的 GetMethodID 签名",
            ctor,
        )
        val actual = ctor!!.parameterTypes.joinToString("") { descriptorOf(it) }
        assertEquals(
            "RimeProcessResult 构造签名与 rime_jni.cc 不一致 —— 不改 C++ 就会 SIGABRT 闪退",
            nativeConstructorSignature("gRimeProcessResultClass", "gRimeProcessResultCtor"),
            "($actual)V",
        )
    }

    @Test
    fun `候选类签名同样受 JNI 约束`() {
        val ctor = RimeCandidate::class.java.constructors
            .firstOrNull { it.parameterCount == 2 }
        assertNotNull("RimeCandidate 构造器变了：rime_jni.cc 的 gRimeCandidateCtor 也要同步", ctor)
        val actual = ctor!!.parameterTypes.joinToString("") { descriptorOf(it) }
        assertEquals(
            "RimeCandidate 构造签名与 rime_jni.cc 不一致",
            nativeConstructorSignature("gRimeCandidateClass", "gRimeCandidateCtor"),
            "($actual)V",
        )
    }

    @Test
    fun `composition 类签名同样受 JNI 约束`() {
        val kotlinSignature = kotlinConstructorSignature(RimeComposition::class.java, 9)
        val nativeSignature = nativeConstructorSignature(
            "gRimeCompositionClass",
            "gRimeCompositionCtor",
        )
        assertEquals("RimeComposition 构造签名与 rime_jni.cc 不一致", nativeSignature, kotlinSignature)
    }
}
