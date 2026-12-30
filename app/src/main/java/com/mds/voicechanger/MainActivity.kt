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
import kotlin.concurrent.thread
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private var recorder: AudioRecord? = null
    private var player: AudioTrack? = null
    @Volatile private var running = false
    @Volatile private var pitch = 1.0f
    @Volatile private var robot = false
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showUI()
    }

    private fun showUI() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 35, 28, 25)
            setBackgroundColor(Color.rgb(15, 17, 35))
        }

        fun heading(value: String, size: Float, color: Int) =
            TextView(this).apply {
                text = value
                textSize = size
                setTextColor(color)
                gravity = Gravity.CENTER
                setPadding(8, 15, 8, 15)
            }

        layout.addView(heading("MDS VOICE CHANGER", 27f, Color.WHITE))
        layout.addView(heading("Your Voice • Your Style", 15f, Color.LTGRAY))

        status = heading("● READY", 18f, Color.GREEN)
        layout.addView(status)

        layout.addView(heading("SELECT VOICE EFFECT", 18f, Color.WHITE))

        val effects = listOf(
            Triple("Normal", 1.0f, false),
            Triple("Female", 1.35f, false),
            Triple("Male", 0.80f, false),
            Triple("Child", 1.55f, false),
            Triple("Deep Voice", 0.70f, false),
            Triple("Robot", 1.0f, true),
            Triple("Cartoon", 1.65f, true),
            Triple("Alien", 0.65f, true)
        )

        effects.forEach { effect ->
            val button = Button(this).apply {
                text = effect.first
                setOnClickListener {
                    pitch = effect.second
                    robot = effect.third
                    status.text = "Selected: ${effect.first}"
                }
            }
            layout.addView(button)
        }

        val start = Button(this).apply {
            text = "START LIVE VOICE"
            setOnClickListener { startVoice() }
        }
        layout.addView(start)

        val stop = Button(this).apply {
            text = "STOP VOICE"
            setOnClickListener { stopVoice() }
        }
        layout.addView(stop)

        layout.addView(
            heading(
                "Use earphones to reduce microphone feedback. " +
                "This version processes microphone audio inside this app.",
                13f, Color.LTGRAY
            )
        )

        setContentView(ScrollView(this).apply { addView(layout) })
    }

    private fun startVoice() {
        if (running) return

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 101)
            return
        }

        thread {
            try {
                val rate = 44100
                val minBuffer = AudioRecord.getMinBufferSize(
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )

                if (minBuffer <= 0) throw Exception("Microphone unavailable")

                val input = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuffer * 2
                )

                val output = AudioTrack(
                    AudioManager.STREAM_MUSIC,
                    rate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuffer * 2,
                    AudioTrack.MODE_STREAM
                )

                recorder = input
                player = output
                running = true

                input.startRecording()
                output.play()

                runOnUiThread { status.text = "● LIVE VOICE ACTIVE" }

                val buffer = ShortArray(minBuffer / 2)

                while (running) {
                    val count = input.read(buffer, 0, buffer.size)
                    if (count > 0) {
                        if (robot) {
                            for (i in 0 until count) {
                                buffer[i] = ((buffer[i].toInt() / 2048) * 2048)
                                    .toShort()
                            }
                        }
                        output.setPlaybackRate(
                            (rate * pitch).roundToInt()
                        )
                        output.write(buffer, 0, count)
                    }
                }

                input.stop()
                output.stop()
                input.release()
                output.release()

            } catch (e: Exception) {
                running = false
                runOnUiThread {
                    status.text = "Audio error: ${e.message}"
                }
            }
        }
    }

    private fun stopVoice() {
        running = false
        try { recorder?.stop() } catch (_: Exception) {}
        runOnUiThread { status.text = "● STOPPED" }
    }

    override fun onDestroy() {
        stopVoice()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode, permissions, grantResults
        )
        if (requestCode == 101 &&
            grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startVoice()
        }
    }
}
