package com.byso.musicproducer

import android.app.Application
import com.byso.musicproducer.data.Library

class App : Application() {
    override fun onCreate() { super.onCreate(); 
        com.byso.musicproducer.diag.Diag.init(this) // first, so it can catch anything after it
        Library.init(this)
        com.byso.musicproducer.taste.Taste.init(this)
        com.byso.musicproducer.diag.Diag.readLastExits()
    }
}
