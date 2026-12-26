package id.thistime.alarm

import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import kotlin.math.abs

/**
 * Menghitung push up dengan HP berdiri DI DEPAN KEPALA (kamera depan menghadap wajah dan bahu).
 *
 * Sinyal yang dipakai: posisi vertikal hidung dibanding posisi atasnya, diukur dalam satuan
 * "lebar bahu". Jadi tidak bergantung pada jarak HP. Saat turun, kepala makin dekat ke lantai
 * dan hidung turun di dalam frame.
 *
 *  1. SEARCH : menunggu wajah dan kedua bahu terlihat, bahu rata.
 *  2. HOLD   : posisi atas ditahan stabil 1,5 detik (mencegah hitungan palsu saat HP diatur).
 *  3. COUNT  : satu repetisi sah kalau hidung turun cukup dalam lalu kembali ke atas dalam waktu wajar.
 * Kalau wajah/bahu hilang lebih dari 2 detik, kembali ke SEARCH.
 */
class PoseAnalyzer(
    private val onState: (String) -> Unit,
    private val onRep: () -> Unit
) : ImageAnalysis.Analyzer {

    private companion object {
        const val MIN_SCORE = 0.5f              // keyakinan minimal hidung dan bahu
        const val HOLD_MS = 1500L               // lama menahan posisi atas
        const val MAX_SHOULDER_TILT = 0.35f     // bahu harus cukup rata (selisih tinggi / lebar bahu)
        const val MAX_HOLD_NOSE_SWING = 0.20f   // goyangan hidung maksimal saat menahan (satuan lebar bahu)
        const val MAX_HOLD_WIDTH_SWING = 0.15f  // goyangan lebar bahu maksimal saat menahan
        const val DOWN_D = 0.30f                // hidung turun segini (x lebar bahu) = dianggap di bawah
        const val UP_D = 0.12f                  // kembali ke bawah angka ini = dianggap di atas lagi
        const val LOST_MS = 2000L
        const val MIN_REP_MS = 700L
        const val MAX_REP_MS = 8000L
    }

    private enum class Phase { SEARCH, HOLD, COUNT }

    private val detector = PoseDetection.getClient(
        PoseDetectorOptions.Builder().setDetectorMode(PoseDetectorOptions.STREAM_MODE).build()
    )

    private var phase = Phase.SEARCH
    private val ys = ArrayDeque<Float>()
    private val ws = ArrayDeque<Float>()
    private var lostSince = 0L

    // HOLD
    private var holdStart = 0L
    private val holdY = ArrayList<Float>()
    private val holdW = ArrayList<Float>()

    // COUNT
    private var topY = 0f
    private var topW = 1f
    private var down = false
    private var leftTop = 0L
    private var peak = 0f
    private var lastRep = 0L

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(p: ImageProxy) {
        val img = p.image
        if (img == null) { p.close(); return }
        detector.process(InputImage.fromMediaImage(img, p.imageInfo.rotationDegrees))
            .addOnSuccessListener { handle(it) }
            .addOnCompleteListener { p.close() }
    }

    private fun <T : Comparable<T>> median(l: List<T>): T = l.sorted()[l.size / 2]

    private fun reset() {
        phase = Phase.SEARCH
        holdY.clear(); holdW.clear(); ys.clear(); ws.clear()
        down = false; leftTop = 0L; lostSince = 0L; peak = 0f
    }

    private fun handle(pose: Pose) {
        val now = System.currentTimeMillis()
        val nose = pose.getPoseLandmark(PoseLandmark.NOSE)
        val ls = pose.getPoseLandmark(PoseLandmark.LEFT_SHOULDER)
        val rs = pose.getPoseLandmark(PoseLandmark.RIGHT_SHOULDER)
        if (nose == null || ls == null || rs == null ||
            minOf(nose.inFrameLikelihood, ls.inFrameLikelihood, rs.inFrameLikelihood) < MIN_SCORE
        ) { onLost(now); return }
        lostSince = 0L

        val w0 = abs(ls.position.x - rs.position.x)
        if (w0 < 1f) return
        val tilt = abs(ls.position.y - rs.position.y) / w0

        // Median 5 frame terakhir supaya tidak loncat karena noise.
        ys.addLast(nose.position.y); if (ys.size > 5) ys.removeFirst()
        ws.addLast(w0); if (ws.size > 5) ws.removeFirst()
        val y = median(ys.toList())
        val w = median(ws.toList())
        val level = tilt <= MAX_SHOULDER_TILT

        when (phase) {
            Phase.SEARCH -> {
                if (level) {
                    phase = Phase.HOLD
                    holdStart = now
                    holdY.clear(); holdW.clear(); holdY.add(y); holdW.add(w)
                    onState("Tahan posisi atas…")
                } else onState("Ratakan bahu, dan pastikan wajah serta kedua bahu terlihat.")
            }

            Phase.HOLD -> {
                if (!level) { reset(); onState("Ratakan bahu."); return }
                holdY.add(y); holdW.add(w)
                val elapsed = now - holdStart
                if (elapsed < HOLD_MS) { onState("Tahan posisi atas… ${elapsed * 100 / HOLD_MS}%"); return }

                val wRef = median(holdW)
                val noseSwing = (holdY.maxOrNull()!! - holdY.minOrNull()!!) / wRef
                val widthSwing = (holdW.maxOrNull()!! - holdW.minOrNull()!!) / wRef
                if (noseSwing <= MAX_HOLD_NOSE_SWING && widthSwing <= MAX_HOLD_WIDTH_SWING) {
                    topY = median(holdY); topW = wRef
                    down = false; leftTop = 0L; peak = 0f
                    phase = Phase.COUNT
                    onState("Terlacak! Mulai push up.")
                } else {
                    holdStart = now
                    holdY.clear(); holdW.clear()
                    onState("Tahan posisi, jangan bergerak.")
                }
            }

            Phase.COUNT -> {
                val d = (y - topY) / topW      // seberapa dalam hidung turun, dalam satuan lebar bahu
                if (!down) {
                    if (d <= UP_D) {
                        if (leftTop != 0L && peak > 0.15f) onState("Turun sedikit lebih dalam.")
                        leftTop = 0L; peak = 0f
                        topY = topY * 0.9f + y * 0.1f          // ikuti pergeseran kecil HP
                    } else {
                        if (leftTop == 0L) leftTop = now
                        if (d > peak) peak = d
                    }
                    if (d >= DOWN_D) { down = true; peak = d }
                } else {
                    if (d > peak) peak = d
                    if (d <= UP_D) {
                        down = false
                        val dur = now - leftTop
                        leftTop = 0L; peak = 0f
                        if (dur in MIN_REP_MS..MAX_REP_MS && now - lastRep > 500) {
                            lastRep = now
                            onRep()
                        }
                    }
                }
                onState("${if (down) "Bawah" else "Atas"} | turun ${(d * 100).toInt().coerceAtLeast(0)}%")
            }
        }
    }

    private fun onLost(now: Long) {
        if (phase == Phase.COUNT) {
            if (lostSince == 0L) lostSince = now
            if (now - lostSince > LOST_MS) {
                reset()
                onState("Wajah atau bahu hilang. Atur ulang, lalu tahan posisi atas.")
            } else onState("Wajah atau bahu tidak terlihat jelas…")
        } else {
            reset()
            onState("Taruh HP berdiri di depan kepala, kamera menghadap wajah dan bahu.")
        }
    }
}
