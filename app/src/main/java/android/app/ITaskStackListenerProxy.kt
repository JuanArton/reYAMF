package android.app

import net.bytebuddy.ByteBuddy
import net.bytebuddy.android.AndroidClassLoadingStrategy
import net.bytebuddy.implementation.MethodDelegation
import net.bytebuddy.implementation.bind.annotation.AllArguments
import net.bytebuddy.implementation.bind.annotation.Origin
import net.bytebuddy.implementation.bind.annotation.RuntimeType
import net.bytebuddy.matcher.ElementMatchers
import java.io.File
import java.lang.reflect.Method

object ITaskStackListenerProxy {
    val byteBuddyStrategy = AndroidClassLoadingStrategy.Wrapping(File("/data/system/reYAMF").also { it.mkdirs() })
    fun newInstance(
        classLoader: ClassLoader,
        intercept: (Array<Any?>, Method) -> Any?
    ): ITaskStackListener {
        val combinedLoader = object : ClassLoader(classLoader) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> {
                return try {
                    classLoader.loadClass(name)
                } catch (e: ClassNotFoundException) {
                    val moduleLoader = ITaskStackListenerProxy::class.java.classLoader
                    moduleLoader?.loadClass(name) ?: throw e
                }
            }
        }
        return ByteBuddy()
            .subclass(ITaskStackListener.Stub::class.java)
            .method(ElementMatchers.isDeclaredBy(ITaskStackListener::class.java))
            .intercept(MethodDelegation.to(object {
                @RuntimeType
                fun intercept(
                    @AllArguments allArguments: Array<Any?>,
                    @Origin method: Method
                ) {
                    intercept(allArguments, method)
                }
            }))
            .make()
            .load(combinedLoader, byteBuddyStrategy)
            .loaded
            .getDeclaredConstructor()
            .newInstance()
    }
}