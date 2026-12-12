package com.pickle.m02s

import android.app.Application
import android.util.Log
import com.oudmon.ble.base.bluetooth.BleBaseControl
import com.oudmon.ble.base.bluetooth.BleOperateManager
import com.oudmon.ble.base.communication.LargeDataHandler

/**
 * 벤더 SDK 초기화.
 *
 * 샘플 앱(CyanBridge MyApplication)이 쓰는 순서를 그대로 따른다:
 *   BleBaseControl.setmContext → LargeDataHandler.getInstance → BleOperateManager.getInstance(app) → init()
 * BLE 링크는 "진단 모드"에서만 연다. 평소에는 안경 앱(HeyCyan)이 링크를 쥐고 있어야
 * 촬영·전송(인증 게이트 통과)이 가능하기 때문이다.
 */
class App : Application() {

    override fun onCreate() {
        super.onCreate()
        runCatching {
            BleBaseControl.getInstance(this).setmContext(this)
            LargeDataHandler.getInstance()
            BleOperateManager.getInstance(this)
            BleOperateManager.getInstance().setApplication(this)
            BleOperateManager.getInstance().init()
            Log.i(TAG, "vendor SDK initialised")
        }.onFailure { Log.w(TAG, "vendor SDK init failed (BLE 비활성으로 계속 진행)", it) }
    }

    companion object {
        private const val TAG = "M02sApp"
    }
}
