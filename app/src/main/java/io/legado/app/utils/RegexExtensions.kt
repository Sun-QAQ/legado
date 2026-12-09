package io.legado.app.utils

import com.script.ScriptBindings
import com.script.rhino.RhinoScriptEngine
import io.legado.app.exception.RegexTimeoutException
import java.util.regex.Matcher

/**
 * 在每次字符访问时检查截止时间的可中断字符序列，用于安全中止灾难性回溯正则。
 */
internal class TimeoutCharSequence(
    private val delegate: CharSequence,
    private val deadlineNanos: Long,
    private val regex: Regex
) : CharSequence {
    private var stepCount = 0

    override val length: Int get() = delegate.length

    override fun get(index: Int): Char {
        if ((++stepCount and 0x3F) == 0 && System.nanoTime() > deadlineNanos) {
            throw RegexTimeoutException("替换超时\n替换规则$regex")
        }
        return delegate[index]
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
        if (System.nanoTime() > deadlineNanos) {
            throw RegexTimeoutException("替换超时\n替换规则$regex")
        }
        return TimeoutCharSequence(delegate.subSequence(startIndex, endIndex), deadlineNanos, regex)
    }

    override fun toString(): String = delegate.toString()
}

/**
 * 带有超时检测的正则替换
 */
fun CharSequence.replace(regex: Regex, replacement: String, timeout: Long): String {
    val charSequence = this@replace
    val isJs = replacement.startsWith("@js:")
    val replacement1 = if (isJs) replacement.substring(4) else replacement
    val safeTimeoutMs = timeout.coerceAtLeast(1L)
    val deadlineNanos = System.nanoTime() + safeTimeoutMs * 1_000_000L
    val guardedInput = TimeoutCharSequence(charSequence, deadlineNanos, regex)
    val pattern = regex.toPattern()
    val matcher = pattern.matcher(guardedInput)
    val stringBuffer = StringBuffer()
    while (matcher.find()) {
        if (System.nanoTime() > deadlineNanos) {
            throw RegexTimeoutException("替换超时\n替换规则$regex")
        }
        if (isJs) {
            val jsResult = RhinoScriptEngine.run {
                val bindings = ScriptBindings()
                bindings["result"] = matcher.group()
                eval(replacement1, bindings)
            }.toString()
            val quotedResult = Matcher.quoteReplacement(jsResult)
            matcher.appendReplacement(stringBuffer, quotedResult)
        } else {
            matcher.appendReplacement(stringBuffer, replacement1)
        }
    }
    matcher.appendTail(stringBuffer)
    return stringBuffer.toString()
}

