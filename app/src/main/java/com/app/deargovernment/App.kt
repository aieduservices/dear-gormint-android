package com.app.deargovernment

import android.app.Application
import com.app.deargovernment.data.Api
import com.app.deargovernment.data.AppConfigStore
import com.app.deargovernment.data.LastPlace
import com.app.deargovernment.data.Outbox
import com.app.deargovernment.data.Prefs
import com.app.deargovernment.data.ReportStore
import com.app.deargovernment.data.RideStore

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        RideStore.init(this)
        ReportStore.init(this)
        Prefs.init(this)
        Api.init(this)
        Outbox.init(this)
        LastPlace.init(this)
        AppConfigStore.init(this)
    }
}
