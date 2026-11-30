package kr.joyens.cardscanner

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kr.joyens.cardscanner.databinding.ActivityMainBinding
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private var photoUri: Uri? = null
    private var bitmap: Bitmap? = null
    private val recognizer by lazy {
        TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    }
    private val prefs by lazy { getSharedPreferences("settings", Context.MODE_PRIVATE) }
    private val apiKey: String get() = prefs.getString("api_key", "").orEmpty()

    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) photoUri?.let { onImage(it) }
    }
    private var savedContactUri: Uri? = null
    private val insertContact = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data
        if (r.resultCode == RESULT_OK) {
            savedContactUri = uri
            setStatus(getString(R.string.saved_ok, read().name.ifBlank { read().company }))
            b.btnOpenContact.visibility = if (uri != null) View.VISIBLE else View.GONE
        } else {
            setStatus(getString(R.string.saved_cancel), error = true)
        }
    }
    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onImage(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        // 안드로이드 15의 전체화면 표시에서 상태바·내비게이션바와 겹치지 않게
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        b.btnCamera.setOnClickListener { openCamera() }
        b.cardFrame.setOnClickListener { openCamera() }
        b.btnGallery.setOnClickListener {
            pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        b.btnRetry.setOnClickListener { bitmap?.let { recognize(it) } }
        b.btnSave.setOnClickListener { saveToContacts() }
        b.btnClear.setOnClickListener { fill(CardInfo()); setStatus(""); b.btnOpenContact.visibility = View.GONE }
        b.btnSettings.setOnClickListener { showSettings() }
        b.btnOpenContact.setOnClickListener {
            savedContactUri?.let { uri ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (e: ActivityNotFoundException) {
                    setStatus(getString(R.string.no_contacts_app), error = true)
                }
            }
        }
        updateMode()
    }

    // ---------- 사진 ----------

    private fun openCamera() {
        val dir = File(cacheDir, "images").apply { mkdirs() }
        val file = File(dir, "card_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        photoUri = uri
        try {
            takePicture.launch(uri)
        } catch (e: ActivityNotFoundException) {
            toast("카메라 앱을 찾을 수 없어요.")
        }
    }

    private fun onImage(uri: Uri) {
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { runCatching { loadBitmap(uri) }.getOrNull() }
            if (bmp == null) {
                setStatus(getString(R.string.err_image), error = true)
                return@launch
            }
            bitmap = bmp
            b.preview.setImageBitmap(bmp)
            b.preview.visibility = View.VISIBLE
            b.placeholder.visibility = View.GONE
            fill(CardInfo())
            recognize(bmp)
        }
    }

    /** 사진을 적당한 크기(긴 변 1600px)로 줄이고, 촬영 방향(EXIF)대로 돌려서 읽는다 */
    private fun loadBitmap(uri: Uri): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1600) sample *= 2
        val raw = contentResolver.openInputStream(uri)!!.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("decode failed")

        val rotation = contentResolver.openInputStream(uri)!!.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }
        var bmp = raw
        if (rotation != 0f) {
            val m = Matrix().apply { postRotate(rotation) }
            bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
        }
        val longSide = maxOf(bmp.width, bmp.height)
        if (longSide > 1600) {
            val s = 1600f / longSide
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true)
        }
        return bmp
    }

    // ---------- 인식 ----------

    private fun recognize(bmp: Bitmap) {
        lifecycleScope.launch {
            busy(true)
            setStatus(getString(R.string.reading))
            var note: String? = null
            val info: CardInfo? = try {
                if (apiKey.isNotBlank()) {
                    try {
                        ClaudeReader.read(bmp, apiKey)
                    } catch (e: Exception) {
                        note = e.message ?: "연결 오류"
                        readOnDevice(bmp)
                    }
                } else {
                    readOnDevice(bmp)
                }
            } catch (e: Exception) {
                null
            }
            busy(false)
            when {
                info == null -> setStatus(getString(R.string.err_ocr), error = true)
                info.isEmpty() -> setStatus(getString(R.string.nothing), error = true)
                else -> {
                    fill(info)
                    if (note != null) setStatus(getString(R.string.err_claude, note), error = true)
                    else setStatus(getString(R.string.done))
                }
            }
        }
    }

    private suspend fun readOnDevice(bmp: Bitmap): CardInfo {
        val result = recognizer.process(InputImage.fromBitmap(bmp, 0)).await()
        val lines = result.textBlocks.flatMap { block ->
            block.lines.map { CardParser.Line(it.text, it.boundingBox?.height() ?: 0) }
        }
        return CardParser.parse(lines)
    }

    // ---------- 연락처 저장 ----------

    private fun saveToContacts() {
        val c = read()
        if (c.isEmpty()) {
            setStatus(getString(R.string.need_data), error = true)
            return
        }
        val intent = Intent(ContactsContract.Intents.Insert.ACTION).apply {
            type = ContactsContract.RawContacts.CONTENT_TYPE
            // 이름이 없으면 회사명을 이름 자리에 넣어 연락처 목록에서 찾을 수 있게
            val display = c.name.ifBlank { c.company }
            if (display.isNotBlank()) putExtra(ContactsContract.Intents.Insert.NAME, display)
            if (c.mobile.isNotBlank()) {
                putExtra(ContactsContract.Intents.Insert.PHONE, c.mobile)
                putExtra(ContactsContract.Intents.Insert.PHONE_TYPE, CommonDataKinds.Phone.TYPE_MOBILE)
            }
            if (c.phone.isNotBlank()) {
                putExtra(ContactsContract.Intents.Insert.SECONDARY_PHONE, c.phone)
                putExtra(ContactsContract.Intents.Insert.SECONDARY_PHONE_TYPE, CommonDataKinds.Phone.TYPE_WORK)
            }
            if (c.fax.isNotBlank()) {
                putExtra(ContactsContract.Intents.Insert.TERTIARY_PHONE, c.fax)
                putExtra(ContactsContract.Intents.Insert.TERTIARY_PHONE_TYPE, CommonDataKinds.Phone.TYPE_FAX_WORK)
            }
            if (c.email.isNotBlank()) {
                putExtra(ContactsContract.Intents.Insert.EMAIL, c.email)
                putExtra(ContactsContract.Intents.Insert.EMAIL_TYPE, CommonDataKinds.Email.TYPE_WORK)
            }
            if (c.address.isNotBlank()) {
                putExtra(ContactsContract.Intents.Insert.POSTAL, c.address)
                putExtra(ContactsContract.Intents.Insert.POSTAL_TYPE, CommonDataKinds.StructuredPostal.TYPE_WORK)
            }
            if (c.memo.isNotBlank()) putExtra(ContactsContract.Intents.Insert.NOTES, c.memo)

            // 회사·부서·직책, 웹사이트는 상세 데이터로 넣는다
            val data = ArrayList<ContentValues>()
            if (c.company.isNotBlank() || c.title.isNotBlank() || c.department.isNotBlank()) {
                data += ContentValues().apply {
                    put(ContactsContract.Data.MIMETYPE, CommonDataKinds.Organization.CONTENT_ITEM_TYPE)
                    put(CommonDataKinds.Organization.COMPANY, c.company)
                    put(CommonDataKinds.Organization.TITLE, c.title)
                    put(CommonDataKinds.Organization.DEPARTMENT, c.department)
                    put(CommonDataKinds.Organization.TYPE, CommonDataKinds.Organization.TYPE_WORK)
                }
            }
            if (c.website.isNotBlank()) {
                data += ContentValues().apply {
                    put(ContactsContract.Data.MIMETYPE, CommonDataKinds.Website.CONTENT_ITEM_TYPE)
                    put(CommonDataKinds.Website.URL, c.website)
                    put(CommonDataKinds.Website.TYPE, CommonDataKinds.Website.TYPE_WORK)
                }
            }
            if (data.isNotEmpty()) putParcelableArrayListExtra(ContactsContract.Intents.Insert.DATA, data)
            putExtra("finishActivityOnSaveCompleted", true)
        }
        b.btnOpenContact.visibility = View.GONE
        try {
            insertContact.launch(intent)
        } catch (e: ActivityNotFoundException) {
            setStatus(getString(R.string.no_contacts_app), error = true)
        }
    }

    // ---------- 설정 (Claude API 키) ----------

    private fun showSettings() {
        val input = EditText(this).apply {
            hint = getString(R.string.settings_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(apiKey)
            textSize = 16f
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_title)
            .setMessage(R.string.settings_msg)
            .setView(box)
            .setPositiveButton(R.string.save) { _, _ ->
                prefs.edit().putString("api_key", input.text.toString().trim()).apply()
                updateMode()
            }
            .setNeutralButton(R.string.remove_key) { _, _ ->
                prefs.edit().remove("api_key").apply()
                updateMode()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun updateMode() {
        b.mode.setText(if (apiKey.isNotBlank()) R.string.mode_claude else R.string.mode_local)
    }

    // ---------- 화면 도우미 ----------

    private fun fill(c: CardInfo) {
        b.inputName.setText(c.name)
        b.inputCompany.setText(c.company)
        b.inputDepartment.setText(c.department)
        b.inputTitle.setText(c.title)
        b.inputMobile.setText(c.mobile)
        b.inputPhone.setText(c.phone)
        b.inputFax.setText(c.fax)
        b.inputEmail.setText(c.email)
        b.inputWebsite.setText(c.website)
        b.inputAddress.setText(c.address)
        b.inputMemo.setText(c.memo)
    }

    private fun read() = CardInfo(
        name = b.inputName.text.toString().trim(),
        company = b.inputCompany.text.toString().trim(),
        department = b.inputDepartment.text.toString().trim(),
        title = b.inputTitle.text.toString().trim(),
        mobile = b.inputMobile.text.toString().trim(),
        phone = b.inputPhone.text.toString().trim(),
        fax = b.inputFax.text.toString().trim(),
        email = b.inputEmail.text.toString().trim(),
        website = b.inputWebsite.text.toString().trim(),
        address = b.inputAddress.text.toString().trim(),
        memo = b.inputMemo.text.toString().trim(),
    )

    private fun busy(on: Boolean) {
        b.progress.visibility = if (on) View.VISIBLE else View.GONE
        b.btnCamera.isEnabled = !on
        b.btnGallery.isEnabled = !on
        b.btnRetry.visibility = if (on || bitmap == null) View.GONE else View.VISIBLE
    }

    private fun setStatus(text: String, error: Boolean = false) {
        b.status.text = text
        b.status.setTextColor(ContextCompat.getColor(this, if (error) R.color.error else R.color.mute))
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
