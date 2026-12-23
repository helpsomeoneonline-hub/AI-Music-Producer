package com.byso.musicproducer

import android.app.Application
import com.byso.musicproducer.data.Library

class App : Application() {
    override fun onCreate() { super.onCreate(); Library.init(this); com.byso.musicproducer.taste.Taste.init(this) }
}
