package com.exceltyper.autotyper

import android.app.Application

class ExcelAutoTyperApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
