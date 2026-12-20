package app.vpn8

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        SettingsStore.init(this)
        WarpStore.init(this)
        // A fresh process means the VPN is off: make the widget and the icon shortcut say so.
        VpnWidget.refresh(this)
        VpnShortcuts.update(this)
    }
}
