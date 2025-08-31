package com.anofax.handsfree

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import io.noties.markwon.Markwon
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var recognizedText: TextView
    private lateinit var logScrollView: ScrollView
    private lateinit var markwon: Markwon
    private lateinit var startConversationButton: Button

    private var conversationService: ConversationService? = null
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(className: ComponentName, service: IBinder) {
            val binder = service as ConversationService.LocalBinder
            conversationService = binder.getService()
            observeConversationLog()
        }

        override fun onServiceDisconnected(arg0: ComponentName) {
            conversationService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        recognizedText = findViewById(R.id.recognizedText)
        logScrollView = findViewById(R.id.logScrollView)
        markwon = Markwon.create(this)
        startConversationButton = findViewById(R.id.startConversationButton)

        PermissionsHelper.checkAndRequestAllPermissions(this)

        startConversationButton.setOnClickListener {
            val serviceIntent = Intent(this, ConversationService::class.java)
            startForegroundService(serviceIntent)
            bindService(serviceIntent, connection, Context.BIND_AUTO_CREATE)
            startConversationButton.visibility = View.GONE // Hide button after starting
        }
    }

    override fun onStop() {
        super.onStop()
        if (conversationService != null) {
            unbindService(connection)
            conversationService = null;
        }
    }

    private fun observeConversationLog() {
        lifecycleScope.launch {
            conversationService?.conversationLog?.collectLatest { log ->
                markwon.setMarkdown(recognizedText, log)
                logScrollView.post {
                    logScrollView.fullScroll(View.FOCUS_DOWN)
                }
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        PermissionsHelper.handlePermissionsResult(this, requestCode, grantResults)
    }
}