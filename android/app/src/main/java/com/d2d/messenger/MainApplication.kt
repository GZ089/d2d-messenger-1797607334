package com.d2d.messenger

import android.app.Application
import com.facebook.react.PackageList
import com.facebook.react.ReactApplication
import com.facebook.react.ReactNativeHost
import com.facebook.react.ReactPackage
import com.facebook.soloader.SoLoader

class MainApplication : Application(), ReactApplication {
    override val reactNativeHost: ReactNativeHost = object : ReactNativeHost(this) {
        override fun getUseDeveloperSupport(): Boolean = BuildConfig.DEBUG
        override fun getPackages(): List<ReactPackage> =
            PackageList(this).packages.apply { add(D2DPackage()) }
        override fun getJSMainModuleName(): String = "index"
    }
    override fun onCreate() { super.onCreate(); SoLoader.init(this, false) }
}
