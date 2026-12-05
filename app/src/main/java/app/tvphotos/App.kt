package app.tvphotos

import android.app.Application

class App : Application() {
    lateinit var auth: AuthStore
        private set
    lateinit var items: ItemsStore
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        auth = AuthStore(this)
        items = ItemsStore(this, auth)
    }

    companion object {
        lateinit var instance: App
            private set
    }
}
