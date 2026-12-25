package com.example.elderlauncher.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.elderlauncher.R
import com.example.elderlauncher.ui.settings.ContactsSection
import com.google.android.material.button.MaterialButton

/**
 * 设置 → 常用联系人 二级页。
 * 渲染 3 个联系人槽位，点铅笔图标进三级页 [ContactEditActivity]。
 * 右上角「排序」按钮切换行内上移/下移箭头的显隐，平时列表只保留头像、姓名和编辑图标。
 * 复用 [ContactsSection]（用 activity.findViewById 找 favContainer），布局保留该 id 即可。
 */
class ContactsActivity : AppCompatActivity() {
    private val contacts by lazy { ContactsSection(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_contacts)
        findViewById<android.view.View>(R.id.btnContactsBack).setOnClickListener { finish() }

        val btnSort = findViewById<MaterialButton>(R.id.btnSort)
        btnSort.setOnClickListener {
            val sorting = contacts.toggleSorting()
            btnSort.setText(if (sorting) R.string.sort_done else R.string.sort)
        }

        contacts.buildRows()
    }

    override fun onResume() {
        super.onResume()
        // 从编辑页返回时重建列表，让姓名/头像即时刷新（排序模式保持不变）
        contacts.buildRows()
    }
}
