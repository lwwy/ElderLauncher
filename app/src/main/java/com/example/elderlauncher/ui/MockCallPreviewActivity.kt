package com.example.elderlauncher.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.elderlauncher.R
import com.example.elderlauncher.phone.call.CallPreview
import com.example.elderlauncher.phone.call.CallUiMode
import com.google.android.material.button.MaterialButton

/**
 * 设置 → 通话界面预览 二级页。
 *
 * 承载三个本地模拟来电场景，以及一个去电拨号中预览；实际来电 / 通话中界面复用
 * [IncomingCallActivity]，预览模式不绑定 Telecom、不触发真实接听或挂断。
 */
class MockCallPreviewActivity : AppCompatActivity() {

    private companion object {
        const val EXTRA_MOCK_PROXIMITY_NEAR = "extra_mock_proximity_near"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_mock_call)
        findViewById<android.view.View>(R.id.btnMockCallBack).setOnClickListener { finish() }

        findViewById<MaterialButton>(R.id.btnMockCallAvatar).setOnClickListener {
            startActivity(previewIntent(CallPreview.SCENARIO_AVATAR, CallUiMode.INCOMING))
        }
        findViewById<MaterialButton>(R.id.btnMockCallNoAvatar).setOnClickListener {
            startActivity(previewIntent(CallPreview.SCENARIO_NO_AVATAR, CallUiMode.INCOMING))
        }
        findViewById<MaterialButton>(R.id.btnMockCallUnknown).setOnClickListener {
            startActivity(previewIntent(CallPreview.SCENARIO_UNKNOWN, CallUiMode.INCOMING))
        }
        findViewById<MaterialButton>(R.id.btnMockCallDialing).setOnClickListener {
            startActivity(previewIntent(CallPreview.SCENARIO_AVATAR, CallUiMode.DIALING))
        }
        findViewById<MaterialButton>(R.id.btnMockProximityNear).setOnClickListener {
            startActivity(previewIntent(CallPreview.SCENARIO_AVATAR, CallUiMode.ACTIVE, near = true))
        }
        findViewById<MaterialButton>(R.id.btnMockProximityFar).setOnClickListener {
            startActivity(previewIntent(CallPreview.SCENARIO_AVATAR, CallUiMode.ACTIVE, near = false))
        }
    }

    private fun previewIntent(
        scenario: Int,
        mode: Int,
        near: Boolean = false
    ): Intent =
        Intent(this, IncomingCallActivity::class.java).apply {
            putExtra(CallPreview.EXTRA_MOCK_PREVIEW, true)
            putExtra(CallPreview.EXTRA_SCENARIO, scenario)
            putExtra(CallPreview.EXTRA_MOCK_MODE, mode)
            putExtra(EXTRA_MOCK_PROXIMITY_NEAR, near)
        }
}
