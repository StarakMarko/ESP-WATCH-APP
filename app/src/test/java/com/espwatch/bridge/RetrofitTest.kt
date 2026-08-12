package com.espwatch.bridge

import org.junit.Test

class RetrofitTest {
    @Test
    fun testRetrofitInit() {
        val client = RetrofitClient.weatherApi
        println("Retrofit initialized successfully")
    }
}
