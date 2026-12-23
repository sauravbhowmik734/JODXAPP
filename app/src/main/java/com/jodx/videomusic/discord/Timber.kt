package com.jodx.videomusic.discord

import com.jodx.videomusic.util.KLog

/**
 * Minimal stand-in for the Timber calls the ported Discord gateway code makes,
 * routed into JODX's own log so nothing else needs a new dependency.
 */
internal object Timber {
    private const val DEFAULT_TAG = "Discord"

    class Tree(private val tag: String) {
        private fun fmt(msg: String, args: Array<out Any?>): String =
            if (args.isEmpty()) msg else runCatching { String.format(msg, *args) }.getOrDefault(msg)

        fun v(msg: String, vararg args: Any?) = KLog.d(tag, fmt(msg, args))
        fun d(msg: String, vararg args: Any?) = KLog.d(tag, fmt(msg, args))
        fun i(msg: String, vararg args: Any?) = KLog.i(tag, fmt(msg, args))
        fun w(msg: String, vararg args: Any?) = KLog.w(tag, fmt(msg, args))
        fun w(t: Throwable?, msg: String, vararg args: Any?) = KLog.w(tag, fmt(msg, args) + " (" + t?.message + ")")
        fun e(msg: String, vararg args: Any?) = KLog.w(tag, fmt(msg, args))
        fun e(t: Throwable?, msg: String, vararg args: Any?) = KLog.w(tag, fmt(msg, args) + " (" + t?.message + ")")
    }

    fun tag(tag: String) = Tree(tag)
    fun e(t: Throwable?, msg: String, vararg args: Any?) = Tree(DEFAULT_TAG).e(t, msg, *args)
    fun e(msg: String, vararg args: Any?) = Tree(DEFAULT_TAG).e(msg, *args)
    fun w(msg: String, vararg args: Any?) = Tree(DEFAULT_TAG).w(msg, *args)
    fun d(msg: String, vararg args: Any?) = Tree(DEFAULT_TAG).d(msg, *args)
    fun i(msg: String, vararg args: Any?) = Tree(DEFAULT_TAG).i(msg, *args)
}
