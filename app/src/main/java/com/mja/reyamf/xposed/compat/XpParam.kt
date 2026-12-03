package com.mja.reyamf.xposed.compat

import io.github.libxposed.api.XposedInterface

class XpParam(
    val chain: XposedInterface.Chain,

    private val returnsVoid: Boolean = false,
) {
    val thisObject: Any? get() = chain.thisObject
    val args: Array<Any?> get() = chain.args.toTypedArray()

    val method: java.lang.reflect.Method get() = chain.executable as java.lang.reflect.Method

    private var stored: Any? = null
    private var shortCircuit: Boolean = false

    fun seedResultOnly(value: Any?) {
        stored = value
    }

    var result: Any?
        get() = stored
        set(value) {
            stored = if (returnsVoid) null else value
            shortCircuit = true
        }

    fun shortCircuitBefore(): Boolean = shortCircuit
}
