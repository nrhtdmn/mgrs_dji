package com.riis.fpv

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import android.widget.ToggleButton
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import dji.common.camera.SettingsDefinitions.CameraMode
import dji.common.product.Model
import dji.sdk.base.BaseProduct
import dji.sdk.camera.Camera
import dji.sdk.camera.VideoFeeder
import dji.sdk.codec.DJICodecManager
import dji.sdk.products.Aircraft
import dji.sdk.products.HandHeld
import dji.sdk.sdkmanager.DJISDKManager
import mil.nga.mgrs.MGRS
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity(), TextureView.SurfaceTextureListener {

    private var receivedVideoDataListener: VideoFeeder.VideoDataListener? = null
    private var codecManager: DJICodecManager? = null
    private lateinit var videoSurface: TextureView
    private lateinit var mgrsTextView: TextView

    private lateinit var btnCapture: Button
    private lateinit var btnRecord: ToggleButton
    private lateinit var btnModePhoto: Button
    private lateinit var btnModeVideo: Button
    private lateinit var btnShare: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        initUi()

        receivedVideoDataListener = VideoFeeder.VideoDataListener { videoBuffer, size ->
            codecManager?.sendDataToDecoder(videoBuffer, size)
        }

        // Test için simülasyonu başlatır. Gerçek uçuşta startMGRSUpdates() açılmalı.
        startMockMGRSUpdates()
        // startMGRSUpdates()
    }

    private fun initUi() {
        videoSurface = findViewById(R.id.video_previewer_surface)
        mgrsTextView = findViewById(R.id.mgrs_text)
        btnCapture = findViewById(R.id.btn_capture)
        btnRecord = findViewById(R.id.btn_record)
        btnModePhoto = findViewById(R.id.btn_mode_photo)
        btnModeVideo = findViewById(R.id.btn_mode_video)
        btnShare = findViewById(R.id.btn_share)

        videoSurface.surfaceTextureListener = this

        btnCapture.setOnClickListener { captureAction() }
        btnModePhoto.setOnClickListener { switchCameraMode(CameraMode.SHOOT_PHOTO) }
        btnModeVideo.setOnClickListener { switchCameraMode(CameraMode.RECORD_VIDEO) }
        btnShare.setOnClickListener { shareAction() }

        btnRecord.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) startRecord() else stopRecord()
        }
    }

    // --- MGRS FORMATLAMA (1 METRE HASSASİYET) ---
    private fun formatMGRS(lat: Double, lon: Double): String {
        return try {
            val point = mil.nga.grid.features.Point.point(lon, lat)
            val mgrsObj = MGRS.from(point)
            val easting = String.format("%05d", mgrsObj.easting)
            val northing = String.format("%05d", mgrsObj.northing)
            "${mgrsObj.zone}${mgrsObj.band} ${mgrsObj.column}${mgrsObj.row} $easting $northing"
        } catch (e: Exception) { "HATA" }
    }

    // --- PAYLAŞMA FONKSİYONU ---
    private fun shareAction() {
        try {
            val bitmap = videoSurface.bitmap
            if (bitmap == null) {
                showToast("Görüntü henüz hazır değil!")
                return
            }

            // Resmi geçici hafızaya kaydet
            val cachePath = File(cacheDir, "images")
            cachePath.mkdirs()
            val stream = FileOutputStream("$cachePath/drone_view.png")
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            stream.close()

            // Dosyayı dış uygulamalarla paylaşmak için hazırla
            val imageFile = File(cachePath, "drone_view.png")
            val contentUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", imageFile)

            val shareIntent = Intent().apply {
                action = Intent.ACTION_SEND
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                setDataAndType(contentUri, contentResolver.getType(contentUri))
                putExtra(Intent.EXTRA_STREAM, contentUri)
                // Mesaj içeriğine koordinatı ekle
                val coord = mgrsTextView.text.toString()
                putExtra(Intent.EXTRA_TEXT, "BİLGİ PAYLAŞIMI:\n$coord\nGörüntü ektedir.")
            }
            startActivity(Intent.createChooser(shareIntent, "Hedef Bilgisini Gönder"))

        } catch (e: Exception) {
            showToast("Paylaşım hatası!")
            e.printStackTrace()
        }
    }

    // --- SİMÜLASYON ---
    private fun startMockMGRSUpdates() {
        var fakeLat = 38.4237
        var fakeLon = 27.1428
        val handler = Handler(Looper.getMainLooper())
        handler.post(object : Runnable {
            override fun run() {
                fakeLat += 0.00002
                fakeLon += 0.00002
                mgrsTextView.text = "SİMÜLE MGRS: ${formatMGRS(fakeLat, fakeLon)}"
                handler.postDelayed(this, 1000)
            }
        })
    }

    // --- KAMERA KOMUTLARI ---
    private fun captureAction() {
        getCameraInstance()?.startShootPhoto { error ->
            showToast(if (error == null) "Fotoğraf Çekildi" else "Hata: ${error.description}")
        }
    }

    private fun startRecord() {
        getCameraInstance()?.startRecordVideo { error ->
            if (error != null) {
                showToast("Kayıt Başlamadı")
                runOnUiThread { btnRecord.isChecked = false }
            } else { showToast("Kayıt Başladı") }
        }
    }

    private fun stopRecord() {
        getCameraInstance()?.stopRecordVideo { error ->
            showToast(if (error == null) "Kayıt Durduruldu" else "Hata")
        }
    }

    private fun switchCameraMode(mode: CameraMode) {
        getCameraInstance()?.setMode(mode) { error ->
            showToast(if (error == null) "Mod Değiştirildi" else "Hata")
        }
    }

    // --- DJI SİSTEM ALTYAPI ---
    private fun initPreviewer() {
        val product: BaseProduct = getProductInstance() ?: return
        if (product.isConnected && product.model != Model.UNKNOWN_AIRCRAFT) {
            videoSurface.surfaceTextureListener = this
            receivedVideoDataListener?.let {
                VideoFeeder.getInstance().primaryVideoFeed.addVideoDataListener(it)
            }
        }
    }

    private fun getProductInstance(): BaseProduct? = DJISDKManager.getInstance().product
    private fun getCameraInstance(): Camera? {
        val product = getProductInstance() ?: return null
        return if (product is Aircraft) product.camera else (product as? HandHeld)?.camera
    }

    private fun showToast(msg: String?) {
        runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
    }

    override fun onResume() { super.onResume(); initPreviewer() }
    override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) {
        if (codecManager == null) codecManager = DJICodecManager(this, s, w, h)
    }
    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {}
    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean {
        codecManager?.cleanSurface(); codecManager = null; return false
    }
    override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
}