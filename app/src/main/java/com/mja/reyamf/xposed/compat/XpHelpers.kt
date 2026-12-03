package com.mja.reyamf.xposed.compat

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

fun getObjectField(obj: Any?, fieldName: String): Any? {
    if (obj == null) return null
    var clazz: Class<*>? = obj.javaClass
    while (clazz != null) {
        try {
            val field = clazz.getDeclaredField(fieldName)
            field.isAccessible = true
            return field.get(obj)
        } catch (_: NoSuchFieldException) {
            clazz = clazz.superclass
        }
    }
    throw NoSuchFieldException(fieldName)
}

fun setObjectField(obj: Any?, fieldName: String, value: Any?) {
    if (obj == null) return
    var clazz: Class<*>? = obj.javaClass
    while (clazz != null) {
        try {
            val field = clazz.getDeclaredField(fieldName)
            field.isAccessible = true
            field.set(obj, value)
            return
        } catch (_: NoSuchFieldException) {
            clazz = clazz.superclass
        }
    }
    throw NoSuchFieldException(fieldName)
}

fun getIntField(obj: Any?, fieldName: String): Int = getObjectField(obj, fieldName) as Int

fun setIntField(obj: Any?, fieldName: String, value: Int) =
    setObjectField(obj, fieldName, value)

fun callMethod(obj: Any?, methodName: String, vararg args: Any?): Any? {
    if (obj == null) throw NullPointerException("receiver of $methodName is null")
    return obj.invokeMethod(methodName, args, null)
}

fun Any?.getObject(fieldName: String): Any? = getObjectField(this, fieldName)

fun Any?.setObject(fieldName: String, value: Any?) = setObjectField(this, fieldName, value)

fun Any?.getInt(fieldName: String): Int = getIntField(this, fieldName)

@Suppress("UNCHECKED_CAST")
fun <T> Any?.getObjectAs(fieldName: String): T = getObjectField(this, fieldName) as T

@Suppress("UNCHECKED_CAST")
fun <T> Any?.getObjectOrNull(fieldName: String): T? = getObjectField(this, fieldName) as T?

fun Any?.invokeMethod(
    methodName: String,
    args: Array<out Any?>? = null,
    argTypes: Array<Class<*>>? = null,
): Any? {
    val self = this ?: throw NullPointerException("receiver of $methodName is null")
    val actualArgs = args ?: emptyArray()
    var lastError: Throwable? = null
    var clazz: Class<*>? = self.javaClass
    while (clazz != null) {
        val candidates = clazz.declaredMethods.filter { method ->
            method.name == methodName &&
                method.parameterCount == actualArgs.size &&
                (argTypes == null || method.parameterTypes.contentEquals(argTypes))
        }
        for (method in candidates) {
            try {
                method.isAccessible = true
                return method.invoke(self, *actualArgs)
            } catch (e: IllegalArgumentException) {
                lastError = e
            } catch (e: IllegalAccessException) {
                lastError = e
            } catch (e: InvocationTargetException) {
                lastError = e
            }
        }
        clazz = clazz.superclass
    }

    if (argTypes != null) return self.invokeMethod(methodName, args, null)
    throw NoSuchMethodException("$methodName on ${self.javaClass.name}").apply { initCause(lastError) }
}

@Suppress("UNCHECKED_CAST")
fun <T> Any?.invokeMethodAs(
    methodName: String,
    args: Array<out Any?>? = null,
    argTypes: Array<Class<*>>? = null,
): T? = invokeMethod(methodName, args, argTypes) as T?

fun Any?.invokeMethodAuto(methodName: String, vararg args: Any?): Any? =
    invokeMethod(methodName, args, null)

@Suppress("UNCHECKED_CAST")
fun <T> Any?.invokeMethodAutoAs(methodName: String, vararg args: Any?): T? =
    invokeMethod(methodName, args, null) as T?

fun args(vararg args: Any?): Array<Any?> = arrayOf(*args)

fun argTypes(vararg types: Class<*>): Array<Class<*>> = arrayOf(*types)

fun Class<*>.newInstance(
    args: Array<out Any?>? = null,
    argTypes: Array<Class<*>>? = null,
): Any {
    val actualArgs = args ?: emptyArray()
    var lastError: Throwable? = null
    val candidates = declaredConstructors.filter { constructor ->
        constructor.parameterCount == actualArgs.size &&
            (argTypes == null || constructor.parameterTypes.contentEquals(argTypes))
    }
    for (constructor in candidates) {
        try {
            constructor.isAccessible = true
            return constructor.newInstance(*actualArgs)
        } catch (e: IllegalArgumentException) {
            lastError = e
        } catch (e: ReflectiveOperationException) {
            lastError = e
        }
    }
    if (argTypes != null) return newInstance(args, null)
    throw NoSuchMethodException("constructor of $name").apply { initCause(lastError) }
}

fun getStaticObjectField(clazz: Class<*>, fieldName: String): Any? {
    var c: Class<*>? = clazz
    while (c != null) {
        try {
            val field = c.getDeclaredField(fieldName)
            field.isAccessible = true
            return field.get(null)
        } catch (_: NoSuchFieldException) {
            c = c.superclass
        }
    }
    throw NoSuchFieldException(fieldName)
}

fun Method.invokeAuto(receiver: Any?, vararg args: Any?): Any? {
    isAccessible = true
    return invoke(receiver, *args)
}
