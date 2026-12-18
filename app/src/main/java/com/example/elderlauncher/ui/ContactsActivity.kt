package com.example.elderlauncher.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.elderlauncher.R
import com.example.elderlauncher.ui.settings.ContactsSection

/**
 * 设置 → 常用联系人 二级页。
 * 渲染 3 个联系人槽位，点「编辑」进三级页 [ContactEditActivity]。
 * 复用 [ContactsSection]（用 activity.findViewById 找 favContainer），布局保留该 id 即可。
 */
class ContactsActivity : AppCompatActivity() {
    private val contacts by lazy { ContactsSection(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_contacts)
        findViewById<android.view.View>(R.id.btnContactsBack).setOnClickListener { finish() }
        contacts.buildRows()
    }

    override fun onResume() {
        super.onResume()
        // 从编辑页返回时重建列表，让姓名/头像即时刷新
        contacts.buildRows()
    }
}
