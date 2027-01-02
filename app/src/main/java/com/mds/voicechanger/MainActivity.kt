package com.mds.voicechanger

import android.app.Activity
import android.os.Bundle
import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.AudioManager
import android.widget.*
import android.graphics.Color
import android.view.Gravity
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private var recorder: AudioRecord? = null
    private var player: AudioTrack? = null
    @Volatile private var audioThread: Thread? = null
    @Volatile private var running = false
    @Volatile private var pitch = 1.0f
    @Volatile private var brightness = 0.0f
    @Volatile private var robot = false
    @Volatile private var formantProfile = 0.0f
    @Volatile private var formantAmount = 0.0f
    private lateinit var status: TextView
    private lateinit var shizukuStatus: TextView

    private val permissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_REQUEST) {
                runOnUiThread {
                    shizukuStatus.text = if (grantResult == PackageManager.PERMISSION_GRANTED) {
                        "Shizuku permission: GRANTED. System audio routing still needs device compatibility testing."
                    } else {
                        "Shizuku permission: NOT GRANTED."
                    }
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Shizuku.addRequestPermissionResultListener(permissionListener)
        showUI()
        refreshShizukuStatus()
    }

    private fun showUI() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 30, 28, 25)
            setBackgroundColor(Color.rgb(15, 17, 35))
        }

        fun heading(value: String, size: Float, color: Int) =
            TextView(this).apply {
                text = value
                textSize = size
                setTextColor(color)
                gravity = Gravity.CENTER
                setPadding(8, 12, 8, 12)
            }

        layout.addView(heading("MDS VOICE DISGUISER", 24f, Color.WHITE))
        layout.addView(heading("On-device voice tools • No Root", 14f, Color.LTGRAY))

        layout.addView(heading("SYSTEM / SHIZUKU CHECK", 17f, Color.WHITE))
        shizukuStatus = heading("Checking Shizuku…", 13f, Color.YELLOW)
        layout.addView(shizukuStatus)

        layout.addView(Button(this).apply {
            text = "CHECK SHIZUKU"
            setOnClickListener { refreshShizukuStatus() }
        })
        layout.addView(Button(this).apply {
            text = "REQUEST SHIZUKU PERMISSION"
            setOnClickListener { requestShizukuPermission() }
        })

        layout.addView(heading(
            "Important: Shizuku permission alone does not guarantee SIM-call audio injection. " +
                "The phone's Audio HAL must support the required call-routing path. " +
                "This build checks Shizuku only; live-call routing is not enabled yet.",
            12f, Color.rgb(255, 205, 120)
        ))

        status = heading("● READY", 18f, Color.GREEN)
        layout.addView(status)
        layout.addView(heading("STUDIO CONTROLS", 17f, Color.WHITE))
        layout.addView(heading("Pitch shift", 14f, Color.LTGRAY))
        val pitchBar = SeekBar(this).apply {
            max = 240
            progress = 120
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    pitch = 0.5f + progress / 120f
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        layout.addView(pitchBar)
        layout.addView(heading("Tone shaping (separate from formant resonance)", 14f, Color.LTGRAY))
        val brightnessBar = SeekBar(this).apply {
            max = 200
            progress = 100
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    brightness = (progress - 100) / 100f
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        layout.addView(brightnessBar)
        layout.addView(heading("FORMANT SHAPING (VOCAL RESONANCE)", 16f, Color.WHITE))
        layout.addView(heading("Independent resonance profile • experimental", 12f, Color.LTGRAY))
        val formantBar = SeekBar(this).apply {
            max = 200
            progress = 100
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    formantProfile = (progress - 100) / 100f
                    formantAmount = if (progress == 100) 0f else 0.85f
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        layout.addView(formantBar)
        layout.addView(heading("Left: masculine resonance • Center: neutral • Right: feminine resonance", 12f, Color.LTGRAY))
        layout.addView(heading("LOCAL VOICE PREVIEW", 17f, Color.WHITE))

        val effects = listOf(
            Triple("Normal", 1.0f, false),
            Triple("Feminine Preview", 1.25f, false),
            Triple("Masculine Preview", 0.80f, false),
            Triple("Child Preview", 1.55f, false),
            Triple("Deep Voice", 0.70f, false),
            Triple("Robot", 1.0f, true),
            Triple("Cartoon", 1.65f, true),
            Triple("Alien", 0.65f, true)
        )

        effects.forEach { effect ->
            layout.addView(Button(this).apply {
                text = effect.first
                setOnClickListener {
                    pitch = effect.second
                    pitchBar.progress = ((effect.second - 0.5f) * 120f).toInt().coerceIn(0, 240)
                    brightness = if (effect.first.contains("Feminine")) 0.20f else 0.0f
                    formantProfile = when {
                        effect.first.contains("Feminine") || effect.first.contains("Child") -> 0.85f
                        effect.first.contains("Masculine") || effect.first.contains("Deep") -> -0.85f
                        else -> 0f
                    }
                    formantAmount = if (formantProfile == 0f) 0f else 0.85f
                    formantBar.progress = ((formantProfile * 100f) + 100f).toInt().coerceIn(0, 200)
                    brightnessBar.progress = ((brightness * 100f) + 100f).toInt().coerceIn(0, 200)
                    robot = effect.third
                    status.text = "Selected: ${effect.first}"
                }
            })
        }

        layout.addView(Button(this).apply {
            text = "START LOCAL PREVIEW"
            setOnClickListener { startVoice() }
        })
        layout.addView(Button(this).apply {
            text = "STOP PREVIEW"
            setOnClickListener { stopVoice() }
        })

        layout.addView(heading(
            "Use headphones to reduce feedback. This is an in-app microphone monitor only; it does not change SIM or other apps’ call audio. Formant control is experimental resonance shaping, not full LPC formant-preserving pitch shift.",
            12f, Color.LTGRAY
        ))

        setContentView(ScrollView(this).apply { addView(layout) })
    }

    private fun refreshShizukuStatus() {
        val available = try { Shizuku.pingBinder() } catch (_: Exception) { false }
        if (!available) {
            shizukuStatus.text = "Shizuku is not running. Install and start Shizuku using Wireless Debugging."
            return
        }
        val granted = try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) { false }
        shizukuStatus.text = if (granted) {
            "Shizuku connected • permission granted. SIM-call compatibility not yet tested."
        } else {
            "Shizuku connected • permission not granted. Tap Request Permission."
        }
    }

    private fun requestShizukuPermission() {
        if (!Shizuku.pingBinder()) {
            shizukuStatus.text = "Start Shizuku first, then return here."
            return
        }
        try {
            if (Shizuku.isPreV11()) {
                shizukuStatus.text = "Please update Shizuku to a current version."
            } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                shizukuStatus.text = "Shizuku permission is already granted."
            } else {
                Shizuku.requestPermission(SHIZUKU_REQUEST)
            }
        } catch (e: Exception) {
            shizukuStatus.text = "Shizuku error: ${e.message}"
        }
    }

    private fun startVoice() {
        if (running) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 101)
            return
        }

        audioThread = thread {
            var input: AudioRecord? = null
            var output: AudioTrack? = null
            try {
                val rate = 44100
                val minBuffer = AudioRecord.getMinBufferSize(
                    rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                if (minBuffer <= 0) throw Exception("Microphone unavailable")
                input = AudioRecord(
                    MediaRecorder.AudioSource.MIC, rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, minBuffer * 2
                )
                output = AudioTrack(
                    AudioManager.STREAM_MUSIC, rate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, minBuffer * 2,
                    AudioTrack.MODE_STREAM
                )
                recorder = input
                player = output
                running = true
                input.startRecording()
                output.play()
                runOnUiThread { status.text = "● LOCAL PREVIEW ACTIVE" }
                val buffer = ShortArray((minBuffer / 2).coerceAtLeast(512))
                val dsp = VoiceDspEngine(rate)
                dsp.reset()
                while (running) {
                    val count = input.read(buffer, 0, buffer.size)
                    if (count > 0) {
                        dsp.pitchRatio = pitch
                        dsp.tone = brightness
                        dsp.robotAmount = if (robot) 0.85f else 0f
                        dsp.cartoonAmount = if (robot && pitch > 1.4f) 0.65f else 0f
                        dsp.formantProfile = formantProfile
                        dsp.formantAmount = formantAmount
                        dsp.process(buffer, count)
                        output.write(buffer, 0, count)
                    }
                }

            } catch (e: Exception) {
                running = false
                runOnUiThread { status.text = "Audio error: ${e.message ?: "unknown"}" }
            } finally {
                try { if (input?.recordingState == AudioRecord.RECORDSTATE_RECORDING) input?.stop() } catch (_: Exception) {}
                try { if (output?.playState == AudioTrack.PLAYSTATE_PLAYING) output?.stop() } catch (_: Exception) {}
                try { input?.release() } catch (_: Exception) {}
                try { output?.release() } catch (_: Exception) {}
                if (recorder === input) recorder = null
                if (player === output) player = null
                running = false
                runOnUiThread { if (status.text.toString().contains("ACTIVE")) status.text = "● STOPPED" }
            }
        }
    }

    private fun stopVoice() {
        running = false
        try { recorder?.stop() } catch (_: Exception) {}
        try { player?.pause() } catch (_: Exception) {}
        runOnUiThread { status.text = "● STOPPING…" }
    }

    override fun onDestroy() {
        stopVoice()
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startVoice()
        }
    }

    companion object {
        private const val SHIZUKU_REQUEST = 2001
    }
}