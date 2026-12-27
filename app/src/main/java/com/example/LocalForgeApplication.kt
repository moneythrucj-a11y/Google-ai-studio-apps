package com.example

import android.app.Application

class LocalForgeApplication : Application() {
  lateinit var container: LocalForgeContainer
    private set

  override fun onCreate() {
    super.onCreate()
    container = LocalForgeContainer(this)
  }
}
