package id.thistime.alarm

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Layar sederhana tanpa Compose, supaya tetap bisa tampil walaupun penyebab crash ada di Compose. */
class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val report = intent.getStringExtra("report") ?: "(kosong)"
        val pad = (16 * resources.displayMetrics.density).toInt()
        val title = TextView(this).apply {
            text = "It's Time berhenti karena error"; textSize = 18f; setPadding(pad, pad, pad, pad / 2)
        }
        val copy = Button(this).apply {
            text = "Salin laporan error"
            setOnClickListener {
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("crash", report))
                Toast.makeText(this@CrashActivity, "Tersalin. Kirim ke pembuat app.", Toast.LENGTH_SHORT).show()
            }
        }
        val open = Button(this).apply {
            text = "Buka app lagi"
            setOnClickListener {
                startActivity(Intent(this@CrashActivity, MainActivity::class.java).putExtra("skipCrash", true))
                finish()
            }
        }
        val body = TextView(this).apply {
            text = report; textSize = 11f; setTextIsSelectable(true); setPadding(pad, pad / 2, pad, pad)
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title); addView(copy); addView(open); addView(body)
        }
        setContentView(ScrollView(this).apply { addView(col) })
    }
}
