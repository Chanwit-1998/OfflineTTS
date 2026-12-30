package com.example.offlinetts

import android.content.ContentValues
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var tts: OfflineTts? = null
    private var audioTrack: AudioTrack? = null
    private var workJob: Job? = null

    private var lastSamples: FloatArray? = null
    private var lastSampleRate: Int = 22050
    private var speed: Float = 1.0f

    private lateinit var tvModelInfo: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvSpeed: TextView
    private lateinit var btnSaveWav: Button
    private lateinit var btnGenerate: Button
    private lateinit var btnLoadModel: Button

    private val modelDir by lazy {
        File(filesDir, "tts_model").apply { mkdirs() }
    }
    private val onnxFile by lazy { File(modelDir, "model.onnx") }
    private val tokensFile by lazy { File(modelDir, "tokens.txt") }

    private val pickOnnxLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            uri ?: return@registerForActivityResult
            importFile(uri, onnxFile, "ไฟล์โมเดล .onnx")
        }

    private val pickTokensLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            uri ?: return@registerForActivityResult
            importFile(uri, tokensFile, "ไฟล์ tokens.txt")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvModelInfo = findViewById(R.id.tvModelInfo)
        tvStatus = findViewById(R.id.tvStatus)
        tvSpeed = findViewById(R.id.tvSpeed)
        btnSaveWav = findViewById(R.id.btnSaveWav)
        btnGenerate = findViewById(R.id.btnGenerate)
        btnLoadModel = findViewById(R.id.btnLoadModel)

        val btnPickOnnx = findViewById<Button>(R.id.btnPickOnnx)
        val btnPickTokens = findViewById<Button>(R.id.btnPickTokens)
        val btnStop = findViewById<Button>(R.id.btnStop)
        val etText = findViewById<EditText>(R.id.etText)
        val seekSpeed = findViewById<SeekBar>(R.id.seekSpeed)

        updateModelInfo()

        btnPickOnnx.setOnClickListener {
            pickOnnxLauncher.launch(arrayOf("*/*"))
        }

        btnPickTokens.setOnClickListener {
            pickTokensLauncher.launch(arrayOf("text/*", "*/*"))
        }

        btnLoadModel.setOnClickListener {
            loadTtsModel()
        }

        seekSpeed.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                speed = 0.6f + (progress / 100.0f)
                tvSpeed.text = String.format(Locale.US, "ความเร็วเสียง: %.1fx", speed)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        btnGenerate.setOnClickListener {
            val text = etText.text.toString().trim()
            if (text.isEmpty()) {
                tvStatus.text = "สถานะ: กรุณาพิมพ์ข้อความก่อน"
                return@setOnClickListener
            }
            if (tts == null) {
                tvStatus.text = "สถานะ: กรุณากดโหลดโมเดลก่อน"
                return@setOnClickListener
            }
            generateAndPlay(text)
        }

        btnStop.setOnClickListener {
            stopAudio()
            tvStatus.text = "สถานะ: หยุดเล่นเสียงแล้ว"
        }

        btnSaveWav.setOnClickListener {
            val samples = lastSamples
            if (samples == null || samples.isEmpty()) {
                tvStatus.text = "สถานะ: ยังไม่มีเสียงให้บันทึก"
                return@setOnClickListener
            }
            saveWavToDownloads(samples, lastSampleRate)
        }
    }

    private fun importFile(uri: Uri, target: File, label: String) {
        tvStatus.text = "สถานะ: กำลังคัดลอก $label เข้าแอป..."
        uiScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val temp = File(modelDir, target.name + ".tmp")
                    contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(temp).use { output ->
                            input.copyTo(output)
                        }
                    } ?: error("ไม่สามารถเปิดไฟล์ที่เลือกได้")
                    if (target.exists()) target.delete()
                    if (!temp.renameTo(target)) {
                        temp.copyTo(target, overwrite = true)
                        temp.delete()
                    }
                    getDisplayName(uri) ?: target.name
                }
            }
            result.onSuccess { displayName ->
                tvStatus.text = "สถานะ: นำเข้า $label เรียบร้อย ($displayName)"
                updateModelInfo()
            }.onFailure { err ->
                tvStatus.text = "สถานะ: นำเข้าล้มเหลว (${err.message})"
            }
        }
    }

    private fun getDisplayName(uri: Uri): String? {
        return contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }

    private fun updateModelInfo() {
        val onnxStatus = if (onnxFile.exists()) {
            val mb = onnxFile.length() / (1024 * 1024)
            "model.onnx (${mb} MB)"
        } else {
            "ยังไม่มี .onnx"
        }
        val tokensStatus = if (tokensFile.exists()) "tokens.txt พร้อม" else "ยังไม่มี tokens.txt"
        val loadedStatus = if (tts != null) " | โหลดแล้ว" else ""
        tvModelInfo.text = "โมเดล: $onnxStatus • $tokensStatus$loadedStatus"
    }

    private fun loadTtsModel() {
        if (!onnxFile.exists() || !tokensFile.exists()) {
            tvStatus.text = "สถานะ: กรุณานำเข้าทั้งไฟล์ .onnx และ tokens.txt ก่อน"
            return
        }
        btnLoadModel.isEnabled = false
        tvStatus.text = "สถานะ: กำลังโหลดโมเดล Sherpa-ONNX..."

        uiScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    tts?.release()
                    tts = null

                    val vitsConfig = OfflineTtsVitsModelConfig(
                        model = onnxFile.absolutePath,
                        lexicon = "",
                        tokens = tokensFile.absolutePath,
                        dataDir = ""
                    )
                    val modelConfig = OfflineTtsModelConfig(
                        vits = vitsConfig,
                        numThreads = 4,
                        debug = false
                    )
                    val config = OfflineTtsConfig(model = modelConfig)
                    OfflineTts(assetManager = null, config = config)
                }
            }
            btnLoadModel.isEnabled = true
            result.onSuccess { engine ->
                tts = engine
                updateModelInfo()
                tvStatus.text = "สถานะ: โหลดโมเดลสำเร็จ พร้อมสร้างเสียง (Sample rate: ${engine.sampleRate()} Hz)"
            }.onFailure { err ->
                updateModelInfo()
                tvStatus.text = "สถานะ: โหลดโมเดลไม่สำเร็จ (${err.message ?: err.javaClass.simpleName})"
            }
        }
    }

    private fun generateAndPlay(text: String) {
        stopAudio()
        btnGenerate.isEnabled = false
        btnSaveWav.isEnabled = false

        val unsupportedDigits = Regex("[356789]").containsMatchIn(text)
        tvStatus.text = if (unsupportedDigits) {
            "สถานะ: กำลังสร้างเสียง... (พบเลข 3/5/6/7/8/9 โมเดล MMS อาจข้ามเลขเหล่านี้)"
        } else {
            "สถานะ: กำลังสังเคราะห์เสียง..."
        }

        workJob = uiScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val engine = tts ?: error("ยังไม่ได้โหลดโมเดล")
                    val audio = engine.generate(text = text, sid = 0, speed = speed)
                    Pair(audio.samples, audio.sampleRate)
                }
            }
            btnGenerate.isEnabled = true
            result.onSuccess { (samples, sampleRate) ->
                if (samples.isEmpty()) {
                    tvStatus.text = "สถานะ: สร้างเสียงไม่ได้ (ผลลัพธ์ว่าง)"
                    return@onSuccess
                }
                lastSamples = samples
                lastSampleRate = sampleRate
                btnSaveWav.isEnabled = true
                val sec = samples.size.toFloat() / sampleRate.toFloat()
                tvStatus.text = String.format(Locale.US, "สถานะ: กำลังเล่นเสียง (ความยาว %.1f วินาที)", sec)
                playAudio(samples, sampleRate)
            }.onFailure { err ->
                tvStatus.text = "สถานะ: สร้างเสียงล้มเหลว (${err.message ?: err.javaClass.simpleName})"
            }
        }
    }

    private fun playAudio(samples: FloatArray, sampleRate: Int) {
        val pcmBytes = WavWriter.floatToPcm16(samples)
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(pcmBytes.size)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()

        audioTrack = track
        track.write(pcmBytes, 0, pcmBytes.size)
        track.play()
    }

    private fun stopAudio() {
        workJob?.cancel()
        workJob = null
        audioTrack?.run {
            try {
                stop()
            } catch (_: Exception) {
            }
            release()
        }
        audioTrack = null
    }

    private fun saveWavToDownloads(samples: FloatArray, sampleRate: Int) {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "OfflineTTS_$timestamp.wav"

        uiScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val wavBytes = WavWriter.toWavBytes(samples, sampleRate)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                            put(MediaStore.Downloads.MIME_TYPE, "audio/wav")
                            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        }
                        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                            ?: error("ไม่สามารถสร้างไฟล์ใน Downloads ได้")
                        contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(wavBytes)
                        } ?: error("ไม่สามารถเขียนไฟล์ลง Downloads ได้")
                    } else {
                        @Suppress("DEPRECATION")
                        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                        dir.mkdirs()
                        FileOutputStream(File(dir, fileName)).use { out ->
                            out.write(wavBytes)
                        }
                    }
                    fileName
                }
            }
            result.onSuccess { savedName ->
                tvStatus.text = "สถานะ: บันทึกแล้วที่ Downloads/$savedName"
            }.onFailure { err ->
                tvStatus.text = "สถานะ: บันทึกไฟล์ไม่สำเร็จ (${err.message})"
            }
        }
    }

    override fun onDestroy() {
        stopAudio()
        tts?.release()
        tts = null
        uiScope.cancel()
        super.onDestroy()
    }
}
