package com.echoguard.app

import android.app.Application
import com.echoguard.app.state.EchoGuardRepository

/**
 * 听界（EchoGuard）应用入口类，持有全局单实例化的端侧多引擎状态中枢。
 */
class EchoGuardApplication : Application() {

    lateinit var repository: EchoGuardRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = EchoGuardRepository(this)
    }
}
