package com.wap.apnlock.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.MultiFormatWriter
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.wap.apnlock.core.Profile
import org.json.JSONObject

object Share {
    fun text(p: Profile, secrets: Boolean): String = JSONObject(p.json.toString()).apply {
        remove("id")
        remove("is_active")
        if (!secrets) { remove("user"); remove("pass") }
        for (k in keys().asSequence().toList()) if (optString(k).isEmpty()) remove(k)
    }.toString()

    private fun qr(content: String, size: Int): Bitmap {
        val m = MultiFormatWriter().encode(content, BarcodeFormat.QR_CODE, size, size,
            mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.MARGIN to 2))
        val pixels = IntArray(size * size) { if (m.get(it % size, it / size)) 0xFF000000.toInt() else -1 }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }

    fun decode(a: BaseActivity, uri: Uri): String {
        fun open() = a.contentResolver.openInputStream(uri)!!
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 1600) }
        val image = open().use { BitmapFactory.decodeStream(it, null, options) } ?: error("无法读取图片")
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        val source = RGBLuminanceSource(image.width, image.height, pixels)
        return MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source))).text
    }

    fun show(a: BaseActivity, p: Profile) {
        if (p["user"].isEmpty() && p["pass"].isEmpty()) return dialog(a, p, false)
        Ios.alert(a, "包含账号密码吗？", "二维码和文本里的账号密码是明文，拿到的人都能看到。",
            okText = "包含", cancelText = "不包含", onCancel = { dialog(a, p, false) }) {
            dialog(a, p, true)
            true
        }
    }

    private fun dialog(a: BaseActivity, p: Profile, secrets: Boolean) {
        val content = text(p, secrets)
        val d = a.resources.displayMetrics.density
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        box.addView(ImageView(a).apply { setImageBitmap(qr(content, 640)); adjustViewBounds = true },
            LinearLayout.LayoutParams(-1, -2))
        fun action(label: String, run: () -> Unit) = box.addView(TextView(a, null, 0, com.wap.apnlock.R.style.Action).apply {
            text = label
            gravity = android.view.Gravity.CENTER
            setOnClickListener { run() }
        }, LinearLayout.LayoutParams(-1, (48 * d).toInt()))
        action("复制配置文本") {
            a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("apn", content))
            a.toast("已复制")
        }
        action("发送给别人") {
            (a.application as com.wap.apnlock.App).expectingResult = true
            a.startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, content), "分享配置"))
        }
        Ios.alert(a, p.name, "对方在设置里扫码或粘贴即可导入", okText = "完成", custom = box)
    }
}
