package com.mja.reyamf.xposed.compat

import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Constructor
import java.lang.reflect.Method

private fun paramFor(chain: XposedInterface.Chain): XpParam {
    val executable = chain.executable
    val returnsVoid = executable !is Method || executable.returnType == Void.TYPE
    return XpParam(chain, returnsVoid)
}

private fun module(): XposedInterface =
    XpEnv.module ?: error("reYAMF: XposedInterface is not attached yet")

fun XposedInterface.hookMethodBefore(
    method: Method,
    block: (XpParam) -> Unit,
): XposedInterface.HookHandle {
    method.isAccessible = true
    return hook(method).intercept { chain ->
        val param = paramFor(chain)
        block(param)
        if (param.shortCircuitBefore()) param.result else chain.proceed()
    }
}

fun XposedInterface.hookMethodAfter(
    method: Method,
    block: (XpParam) -> Unit,
): XposedInterface.HookHandle {
    method.isAccessible = true
    return hook(method).intercept { chain ->
        val result = chain.proceed()
        val param = paramFor(chain)
        param.seedResultOnly(result)
        block(param)
        param.result
    }
}

fun XposedInterface.hookMethodBeforeAfter(
    method: Method,
    before: (XpParam) -> Unit,
    after: (XpParam) -> Unit,
): XposedInterface.HookHandle {
    method.isAccessible = true
    return hook(method).intercept { chain ->
        val param = paramFor(chain)
        before(param)
        if (param.shortCircuitBefore()) {
            param.result
        } else {
            val result = chain.proceed()
            val post = paramFor(chain)
            post.seedResultOnly(result)
            after(post)
            post.result
        }
    }
}

fun XposedInterface.hookConstructorAfter(
    constructor: Constructor<*>,
    block: (XpParam) -> Unit,
): XposedInterface.HookHandle {
    constructor.isAccessible = true
    return hook(constructor).intercept { chain ->
        chain.proceed()
        block(paramFor(chain))
        null
    }
}

fun XposedInterface.hookAllMethodsNamed(
    clazz: Class<*>,
    methodName: String,
    block: (XpParam) -> Unit,
): List<XposedInterface.HookHandle> =
    clazz.declaredMethods.filter { it.name == methodName }.map { hookMethodBefore(it, block) }

fun XposedInterface.hookAllMethodsBeforeAfter(
    clazz: Class<*>,
    methodName: String,
    before: (XpParam) -> Unit,
    after: (XpParam) -> Unit,
): List<XposedInterface.HookHandle> =
    clazz.declaredMethods.filter { it.name == methodName }
        .map { hookMethodBeforeAfter(it, before, after) }

fun Method.hookBefore(block: (XpParam) -> Unit): XposedInterface.HookHandle =
    module().hookMethodBefore(this, block)

fun Method.hookAfter(block: (XpParam) -> Unit): XposedInterface.HookHandle =
    module().hookMethodAfter(this, block)

fun Method.hookBeforeAfter(
    before: (XpParam) -> Unit,
    after: (XpParam) -> Unit,
): XposedInterface.HookHandle = module().hookMethodBeforeAfter(this, before, after)

fun Constructor<*>.hookAfter(block: (XpParam) -> Unit): XposedInterface.HookHandle =
    module().hookConstructorAfter(this, block)

fun Method.hookReplace(block: (XpParam) -> Unit): XposedInterface.HookHandle {
    isAccessible = true
    return module().hook(this).intercept { chain ->
        val param = paramFor(chain)
        block(param)
        param.result
    }
}

fun Method.hookReturnConstant(value: Any?): XposedInterface.HookHandle {
    isAccessible = true
    return module().hook(this).intercept { chain ->
        val param = paramFor(chain)
        param.result = value
        param.result
    }
}

fun List<Method>.hookBefore(block: (XpParam) -> Unit): List<XposedInterface.HookHandle> =
    map { it.hookBefore(block) }

fun List<Method>.hookAfter(block: (XpParam) -> Unit): List<XposedInterface.HookHandle> =
    map { it.hookAfter(block) }
