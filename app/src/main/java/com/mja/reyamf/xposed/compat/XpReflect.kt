package com.mja.reyamf.xposed.compat

import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method

object XpReflect {

    fun findClass(name: String, loader: ClassLoader): Class<*> =
        Class.forName(name, false, loader)

    fun resolveParameterType(type: Any?, loader: ClassLoader): Class<*> = when (type) {
        null -> error("null parameter type")
        is Class<*> -> type
        is String -> findClass(type, loader)
        else -> error("Unsupported parameter type: $type")
    }

    fun findMethodExact(
        className: String,
        loader: ClassLoader,
        methodName: String,
        vararg parameterTypes: Any?,
    ): Method {
        val clazz = findClass(className, loader)
        val pts = parameterTypes.map { resolveParameterType(it, loader) }.toTypedArray()
        return clazz.getDeclaredMethod(methodName, *pts).apply { isAccessible = true }
    }

    fun findConstructor(
        className: String,
        loader: ClassLoader,
        vararg parameterTypes: Any?,
    ): Constructor<*> {
        val clazz = findClass(className, loader)
        val pts = parameterTypes.map { resolveParameterType(it, loader) }.toTypedArray()
        return clazz.getDeclaredConstructor(*pts).apply { isAccessible = true }
    }
}

fun loadClass(className: String): Class<*> =
    XpReflect.findClass(className, XpEnv.requireClassLoader())

fun loadClass(className: String, loader: ClassLoader): Class<*> =
    XpReflect.findClass(className, loader)

fun loadClassOrNull(className: String): Class<*>? {
    val loader = XpEnv.classLoader ?: return null
    return runCatching { XpReflect.findClass(className, loader) }.getOrNull()
}

fun loadClassOrNull(className: String, loader: ClassLoader): Class<*>? =
    runCatching { XpReflect.findClass(className, loader) }.getOrNull()

fun Class<*>.findAllMethodsInHierarchy(predicate: Method.() -> Boolean): List<Method> {
    val result = mutableListOf<Method>()
    var clazz: Class<*>? = this
    while (clazz != null) {
        clazz.declaredMethods.filterTo(result) { it.predicate() }
        clazz = clazz.superclass
    }
    return result
}

fun Class<*>.findAllMethods(predicate: Method.() -> Boolean): List<Method> =
    findAllMethodsInHierarchy(predicate)

fun Class<*>.findMethod(predicate: Method.() -> Boolean): Method =
    findAllMethodsInHierarchy(predicate).firstOrNull()
        ?: throw NoSuchMethodException("no method matching predicate in $name")

fun Class<*>.findMethodOrNull(predicate: Method.() -> Boolean): Method? =
    findAllMethodsInHierarchy(predicate).firstOrNull()

fun String.findAllMethods(predicate: Method.() -> Boolean): List<Method> =
    loadClass(this).findAllMethods(predicate)

fun String.findAllMethods(loader: ClassLoader, predicate: Method.() -> Boolean): List<Method> =
    loadClass(this, loader).findAllMethods(predicate)

fun String.findMethod(predicate: Method.() -> Boolean): Method =
    loadClass(this).findMethod(predicate)

fun String.findMethod(loader: ClassLoader, predicate: Method.() -> Boolean): Method =
    loadClass(this, loader).findMethod(predicate)

fun String.findMethodOrNull(predicate: Method.() -> Boolean): Method? =
    loadClass(this).findMethodOrNull(predicate)

fun Class<*>.findField(predicate: Field.() -> Boolean): Field {
    var clazz: Class<*>? = this
    while (clazz != null) {
        clazz.declaredFields.firstOrNull { it.predicate() }
            ?.let { return it.apply { isAccessible = true } }
        clazz = clazz.superclass
    }
    throw NoSuchFieldException("no field matching predicate in $name")
}

fun String.findField(predicate: Field.() -> Boolean): Field =
    loadClass(this).findField(predicate)

fun Class<*>.findConstructor(predicate: Constructor<*>.() -> Boolean): Constructor<*> =
    declaredConstructors.firstOrNull { it.predicate() }
        ?.apply { isAccessible = true }
        ?: throw NoSuchMethodException("no constructor matching predicate in $name")

fun String.findConstructor(predicate: Constructor<*>.() -> Boolean): Constructor<*> =
    loadClass(this).findConstructor(predicate)

val Constructor<*>.paramCount: Int get() = parameterCount
val Method.paramCount: Int get() = parameterCount
