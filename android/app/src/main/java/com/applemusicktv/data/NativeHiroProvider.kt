package com.applemusicktv.data

import android.content.Context
import com.applemusicktv.hiro.NativeHiro
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Provides the on-device (Kotlin-native) Hiro facade bound to OkHttp + files/hiro-state. */
@Singleton
class NativeHiroProvider @Inject constructor(
    @ApplicationContext context: Context,
    http: OkHttpHiroHttp,
) {
    val hiro: NativeHiro by lazy {
        NativeHiro(http, File(context.filesDir, "hiro-state"))
    }
}
