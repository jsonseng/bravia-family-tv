package com.braviafamily.tv.webserver

import com.braviafamily.tv.BraviaFamilyApp
import com.braviafamily.tv.data.quark.FixtureSession
import com.google.gson.JsonObject

internal fun buildRoute(app: BraviaFamilyApp, path: String, input: JsonObject): Any? =
    FixtureSession.request(app, path, input)
