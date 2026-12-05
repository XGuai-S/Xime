package com.kingzcheung.xime.calculator

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 计算器引擎
 *
 * 状态机：二操作数输入（左 op 右）→ 实时候选。
 * [calculate] 二操作数用 BigDecimal 保证精度。
 * [evaluate] 完整表达式用 exp4j 支持混合运算/括号/优先级。
 */
class CalculatorEngine {

    private var leftOperand = ""
    private var operator_ = ""
    private var rightOperand = ""
    /** 完整的用户原始输入，如 "44-70+35-70"，不受链式计算影响。 */
    private var rawInput = ""

    fun isActive(): Boolean =
        leftOperand.isNotEmpty() && operator_.isNotEmpty() && rightOperand.isNotEmpty()

    fun getResult(): String {
        if (!isActive()) return ""
        return computeResult() ?: ""
    }

    /** 完整的用户原始输入。 */
    fun getExpression(): String = rawInput

    fun getFormulaResult(): String {
        if (!isActive()) return ""
        val result = getResult()
        if (result.isEmpty()) return ""
        return "$rawInput=$result"
    }

    /** 完整原始表达式候选，如 "44-70+35-70 = -61"。 */
    fun getCandidate(): String? {
        if (!isActive()) return null
        val result = getResult()
        if (result.isEmpty()) return null
        return "$rawInput = $result"
    }

    fun clear() {
        leftOperand = ""
        operator_ = ""
        rightOperand = ""
        rawInput = ""
    }

    fun handleDigit(input: String): Boolean {
        if (operator_.isEmpty()) {
            if (input == ".") {
                if (leftOperand.contains(".")) return false
                if (leftOperand.isEmpty()) leftOperand = "0."
                else leftOperand += "."
            } else {
                leftOperand += input
            }
            rawInput += input
            return false
        } else {
            if (input == ".") {
                if (rightOperand.contains(".")) return false
                if (rightOperand.isEmpty()) rightOperand = "0."
                else rightOperand += "."
            } else {
                rightOperand += input
            }
            rawInput += input
            return true
        }
    }

    fun handleOperator(op: String): Boolean {
        if (leftOperand.isEmpty()) return false
        operator_ = op
        rightOperand = ""
        rawInput += op
        return false
    }

    fun handleDelete(): Boolean {
        rawInput = rawInput.dropLast(1)
        // 链式运算回删后，末尾运算符被删掉但 rawInput 仍是合法算式（如 2+3*4 → 2+3）。
        // 必须依据 rawInput 重建末尾的操作数/运算符，否则 isActive() 误判失活、候选消失。
        rebuildStateFromExpression()
        return isActive()
    }

    /**
     * 从完整表达式重建 leftOperand / operator_ / rightOperand。
     * 引擎用 rawInput 做实际求值（[computeResult]），三操作数状态仅用于 isActive 与
     * 决定后续数字输入落到哪一侧，故重建只需定位最后一个运算符并切分两侧子串。
     * 末尾以运算符结尾时右操作数留空、等待继续输入，与 [handleOperator] 语义一致。
     */
    private fun rebuildStateFromExpression() {
        val expression = rawInput
        val lastOpIndex = expression.indexOfLast { it in "+-*/^" }
        if (lastOpIndex < 0) {
            leftOperand = expression
            operator_ = ""
            rightOperand = ""
            return
        }
        leftOperand = expression.substring(0, lastOpIndex)
        operator_ = expression.substring(lastOpIndex, lastOpIndex + 1)
        rightOperand = expression.substring(lastOpIndex + 1)
    }

    /**
     * 二操作数计算。用 BigDecimal 保证精度（避免 0.3/0.1=2.999…）。
     * 无限小数精确到 10 位显示。
     */
    fun calculate(left: String, op: String, right: String): String? {
        val l = left.toBigDecimalOrNull() ?: return null
        val r = right.toBigDecimalOrNull() ?: return null
        return try {
            val result = when (op) {
                "+" -> l + r
                "-" -> l - r
                "*" -> l * r
                "/" -> {
                    if (r.compareTo(BigDecimal.ZERO) == 0) return null
                    try {
                        l.divide(r)
                    } catch (_: ArithmeticException) {
                        l.divide(r, 10, RoundingMode.HALF_UP)
                    }
                }
                else -> return null
            }
            formatBigDecimal(result.stripTrailingZeros())
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 完整表达式计算，支持混合运算、括号、优先级。
     * 使用 exp4j 引擎，适合 `2+3*4`、`(10+5)/3`、`2^10` 等。
     *
     * 实现已抽到 [ExpressionEvaluator]（大写金额模式的算式复用同一处求值），行为不变。
     */
    fun evaluate(expression: String): String? = ExpressionEvaluator.evaluate(expression)

    /** 用 exp4j 评估完整原始输入，尊重运算符优先级。 */
    private fun computeResult(): String? =
        evaluate(rawInput)

    /** 格式化：整数去 .0，小数最多 10 位。 */
    private fun formatBigDecimal(value: BigDecimal): String {
        val rounded = value.setScale(10, RoundingMode.HALF_UP)
        if (rounded.scale() <= 0 || rounded.stripTrailingZeros().scale() <= 0) {
            return rounded.setScale(0, RoundingMode.HALF_UP).toPlainString()
        }
        return rounded.stripTrailingZeros().toPlainString()
    }
}
