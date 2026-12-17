package com.abrothers.cashreader

import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity

class TamperActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER
        box.setPadding(48, 48, 48, 48)
        val msg = TextView(this)
        msg.text = "This copy of Cash Reader was changed (name, package or signature). It cannot run. Please install the original app from https://github.com/ali71rb-star/Cash-Reader-Created-by-A-Brothers"
        msg.textSize = 20f
        val close = Button(this)
        close.text = "Close"
        close.setOnClickListener { finishAffinity() }
        box.addView(msg)
        box.addView(close)
        setContentView(box)
    }
}
