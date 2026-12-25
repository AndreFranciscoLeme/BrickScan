package com.leme.brickscan

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var items: MutableList<BrickItem>
    private lateinit var rootLayout: LinearLayout
    private lateinit var summaryCard: MaterialCardView
    private lateinit var tvAppTitle: TextView
    private lateinit var tvTotalPieces: TextView
    private lateinit var tvUniqueModels: TextView
    private lateinit var tvStatusHint: TextView
    private lateinit var tvInventoryTitle: TextView
    private lateinit var listContainer: LinearLayout
    private lateinit var btnTheme: MaterialButton

    private val cameraLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bitmap: Bitmap? ->
        if (bitmap != null) {
            identifyBitmap(bitmap)
        }
    }

    private val galleryLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            val bitmap = contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            }
            if (bitmap != null) {
                identifyBitmap(bitmap)
            } else {
                Toast.makeText(this, "Não foi possível abrir a imagem.", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Erro ao carregar foto: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            val json = BrickStore.exportBackupJson(this)
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(this, "Backup exportado com sucesso!", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Erro ao exportar: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            val text = contentResolver.openInputStream(uri)?.use { input ->
                input.bufferedReader(Charsets.UTF_8).readText()
            } ?: throw IllegalStateException("Não foi possível ler o arquivo.")
            val count = BrickStore.importBackupJson(this, text)
            items = BrickStore.loadItems(this)
            refreshUi()
            Toast.makeText(this, "Backup importado ($count modelos)!", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Erro ao importar: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        rootLayout = findViewById(R.id.rootLayout)
        summaryCard = findViewById(R.id.summaryCard)
        tvAppTitle = findViewById(R.id.tvAppTitle)
        tvTotalPieces = findViewById(R.id.tvTotalPieces)
        tvUniqueModels = findViewById(R.id.tvUniqueModels)
        tvStatusHint = findViewById(R.id.tvStatusHint)
        tvInventoryTitle = findViewById(R.id.tvInventoryTitle)
        listContainer = findViewById(R.id.listContainer)
        btnTheme = findViewById(R.id.btnTheme)

        items = BrickStore.loadItems(this)

        btnTheme.setOnClickListener {
            BrickStore.setLightTheme(this, !BrickStore.isLightTheme(this))
            applyTheme()
            refreshUi()
        }
        findViewById<MaterialButton>(R.id.btnUpdate).setOnClickListener {
            checkForUpdate()
        }
        findViewById<MaterialButton>(R.id.btnGallery).setOnClickListener {
            galleryLauncher.launch("image/*")
        }
        findViewById<MaterialButton>(R.id.btnCamera).setOnClickListener {
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 201)
            } else {
                cameraLauncher.launch(null)
            }
        }

        applyTheme()
        refreshUi()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 201 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            cameraLauncher.launch(null)
        } else if (requestCode == 201) {
            Toast.makeText(this, "Permissão de câmera necessária para escanear.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun identifyBitmap(bitmap: Bitmap) {
        val dlg = AlertDialog.Builder(this)
            .setTitle("Identificando peça…")
            .setMessage("Consultando o Brickognize…")
            .setCancelable(false)
            .show()

        thread {
            try {
                val jpegBytes = bitmapToJpeg(bitmap)
                val matches = BrickognizeClient.predict(jpegBytes)
                runOnUiThread {
                    dlg.dismiss()
                    if (matches.isEmpty()) {
                        Toast.makeText(this, "Nenhuma peça reconhecida. Tente uma foto mais perto e iluminada.", Toast.LENGTH_LONG).show()
                    } else {
                        showMatchesDialog(matches)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    dlg.dismiss()
                    AlertDialog.Builder(this)
                        .setTitle("Erro ao identificar")
                        .setMessage("Não foi possível consultar o Brickognize:\n${e.message}")
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }
    }

    private fun bitmapToJpeg(src: Bitmap): ByteArray {
        val maxSide = 960
        val scale = if (maxOf(src.width, src.height) > maxSide) {
            maxSide.toFloat() / maxOf(src.width, src.height).toFloat()
        } else {
            1f
        }
        val resized = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                src,
                (src.width * scale).toInt().coerceAtLeast(1),
                (src.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            src
        }
        val out = ByteArrayOutputStream()
        resized.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return out.toByteArray()
    }

    private fun showMatchesDialog(matches: List<BrickMatch>) {
        val labels = matches.map { m ->
            val pct = (m.score * 100).toInt().coerceIn(0, 100)
            "${m.name} (#${m.id}) — ${pct}%"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Toque para adicionar ao inventário")
            .setItems(labels) { _, which ->
                val chosen = matches[which]
                items = BrickStore.addOrIncrement(
                    this,
                    BrickItem(
                        id = chosen.id,
                        name = chosen.name,
                        type = chosen.type,
                        category = chosen.category,
                        quantity = 1,
                        addedAt = System.currentTimeMillis(),
                        externalUrl = chosen.externalUrl
                    )
                )
                refreshUi()
                Toast.makeText(this, "+1 ${chosen.name} adicionada!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun applyTheme() {
        val light = BrickStore.isLightTheme(this)
        val bg = if (light) Color.parseColor("#F3F4F7") else Color.parseColor("#0B1114")
        val card = if (light) Color.WHITE else Color.parseColor("#151E22")
        val border = if (light) Color.parseColor("#E6E8EE") else Color.parseColor("#243238")
        val txtPrimary = if (light) Color.parseColor("#0F172A") else Color.parseColor("#F1F5F9")
        val txtSecondary = if (light) Color.parseColor("#64748B") else Color.parseColor("#8FA3B0")
        val extraBg = if (light) Color.parseColor("#F7F8FA") else Color.parseColor("#111A1E")

        rootLayout.setBackgroundColor(bg)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = light
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = light

        summaryCard.setCardBackgroundColor(card)
        summaryCard.strokeColor = border

        val chipBg = if (light) Color.WHITE else Color.parseColor("#253640")
        val chipTxt = if (light) Color.parseColor("#0F172A") else Color.parseColor("#F1F5F9")
        listOf(R.id.btnGallery, R.id.btnUpdate, R.id.btnTheme).forEach { id ->
            findViewById<MaterialButton>(id).apply {
                backgroundTintList = ColorStateList.valueOf(chipBg)
                setTextColor(chipTxt)
                strokeColor = ColorStateList.valueOf(border)
                strokeWidth = if (light) (1 * resources.displayMetrics.density).toInt() else 0
            }
        }

        tvAppTitle.setTextColor(txtPrimary)
        tvTotalPieces.setTextColor(txtPrimary)
        tvStatusHint.setTextColor(txtSecondary)
        tvStatusHint.setBackgroundColor(extraBg)
        tvInventoryTitle.setTextColor(txtSecondary)
        btnTheme.text = ""
    }

    private fun refreshUi() {
        val totalQty = items.sumOf { it.quantity }
        tvTotalPieces.text = totalQty.toString()
        tvUniqueModels.text = items.size.toString()
        tvInventoryTitle.text = "Seu inventário (${items.size} modelos)"

        val light = BrickStore.isLightTheme(this)
        val rowBg = if (light) Color.WHITE else Color.parseColor("#151E22")
        val rowBorder = Color.parseColor(if (light) "#E6E8EE" else "#243238")
        val rowTxt = Color.parseColor(if (light) "#0F172A" else "#F1F5F9")
        val rowSub = Color.parseColor(if (light) "#64748B" else "#8FA3B0")
        val accentCol = Color.parseColor("#D4A037")
        val density = resources.displayMetrics.density

        listContainer.removeAllViews()

        if (items.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "Nenhuma peça escaneada ainda.\nToque em \"Escanear peça\" ou \"Galeria\" para começar."
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(rowSub)
                setPadding(24, 48, 24, 48)
            })
        } else {
            items.forEachIndexed { idx, item ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(
                        (14 * density).toInt(),
                        (12 * density).toInt(),
                        (14 * density).toInt(),
                        (12 * density).toInt()
                    )
                    background = GradientDrawable().apply {
                        setColor(rowBg)
                        cornerRadius = 14 * density
                        setStroke((1 * density).toInt(), rowBorder)
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (8 * density).toInt() }
                    setOnClickListener {
                        if (item.externalUrl.isNotEmpty()) {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.externalUrl)))
                        }
                    }
                    setOnLongClickListener {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Remover peça?")
                            .setMessage("${item.name} (#${item.id})")
                            .setPositiveButton("Remover") { _, _ ->
                                items.removeAt(idx)
                                BrickStore.saveItems(this@MainActivity, items)
                                refreshUi()
                            }
                            .setNegativeButton("Cancelar", null)
                            .show()
                        true
                    }
                }

                val left = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                left.addView(TextView(this).apply {
                    text = item.name
                    textSize = 14f
                    paint.isFakeBoldText = true
                    setTextColor(rowTxt)
                    maxLines = 2
                })
                left.addView(TextView(this).apply {
                    text = "ID ${item.id}" + if (item.category.isNotEmpty()) " • ${item.category}" else ""
                    textSize = 12f
                    setTextColor(rowSub)
                })

                val qtyControls = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val btnMinus = TextView(this).apply {
                    text = "−"
                    textSize = 18f
                    setTextColor(rowSub)
                    setPadding(20, 8, 20, 8)
                    setOnClickListener {
                        if (item.quantity > 1) {
                            items[idx] = item.copy(quantity = item.quantity - 1)
                        } else {
                            items.removeAt(idx)
                        }
                        BrickStore.saveItems(this@MainActivity, items)
                        refreshUi()
                    }
                }
                val tvQty = TextView(this).apply {
                    text = "${item.quantity}x"
                    textSize = 15f
                    paint.isFakeBoldText = true
                    setTextColor(accentCol)
                }
                val btnPlus = TextView(this).apply {
                    text = "+"
                    textSize = 18f
                    setTextColor(accentCol)
                    setPadding(20, 8, 8, 8)
                    setOnClickListener {
                        items[idx] = item.copy(quantity = item.quantity + 1)
                        BrickStore.saveItems(this@MainActivity, items)
                        refreshUi()
                    }
                }

                qtyControls.addView(btnMinus)
                qtyControls.addView(tvQty)
                qtyControls.addView(btnPlus)

                row.addView(left)
                row.addView(qtyControls)
                listContainer.addView(row)
            }
        }

        val backupRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, (16 * density).toInt(), 0, (4 * density).toInt())
        }
        val btnExport = MaterialButton(this).apply {
            text = "Exportar backup"
            textSize = 12f
            isAllCaps = false
            cornerRadius = (12 * density).toInt()
            backgroundTintList = ColorStateList.valueOf(rowBg)
            setTextColor(rowTxt)
            strokeColor = ColorStateList.valueOf(rowBorder)
            strokeWidth = (1 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(0, (40 * density).toInt(), 1f).apply {
                marginEnd = (6 * density).toInt()
            }
            setOnClickListener {
                val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(System.currentTimeMillis())
                exportBackupLauncher.launch("brickscan-backup-$dateStr.json")
            }
        }
        val btnImport = MaterialButton(this).apply {
            text = "Importar backup"
            textSize = 12f
            isAllCaps = false
            cornerRadius = (12 * density).toInt()
            backgroundTintList = ColorStateList.valueOf(rowBg)
            setTextColor(rowTxt)
            strokeColor = ColorStateList.valueOf(rowBorder)
            strokeWidth = (1 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(0, (40 * density).toInt(), 1f).apply {
                marginStart = (6 * density).toInt()
            }
            setOnClickListener {
                importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            }
        }
        backupRow.addView(btnExport)
        backupRow.addView(btnImport)
        listContainer.addView(backupRow)

        val extraRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        val btnAddManual = MaterialButton(this).apply {
            text = "+ Manual"
            textSize = 12f
            isAllCaps = false
            cornerRadius = (12 * density).toInt()
            backgroundTintList = ColorStateList.valueOf(rowBg)
            setTextColor(rowTxt)
            strokeColor = ColorStateList.valueOf(rowBorder)
            strokeWidth = (1 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(0, (40 * density).toInt(), 1f).apply {
                marginEnd = (6 * density).toInt()
            }
            setOnClickListener { showManualAddDialog() }
        }
        val btnFindSets = MaterialButton(this).apply {
            text = "Buscar sets"
            textSize = 12f
            isAllCaps = false
            cornerRadius = (12 * density).toInt()
            backgroundTintList = ColorStateList.valueOf(accentCol)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, (40 * density).toInt(), 1f).apply {
                marginStart = (6 * density).toInt()
            }
            setOnClickListener { openSetsSearch() }
        }
        extraRow.addView(btnAddManual)
        extraRow.addView(btnFindSets)
        listContainer.addView(extraRow)

        val btnReset = MaterialButton(this).apply {
            text = "Zerar inventário"
            textSize = 12f
            isAllCaps = false
            cornerRadius = (12 * density).toInt()
            backgroundTintList = ColorStateList.valueOf(rowBg)
            setTextColor(Color.parseColor("#EF4444"))
            strokeColor = ColorStateList.valueOf(rowBorder)
            strokeWidth = (1 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (40 * density).toInt()
            ).apply { topMargin = (8 * density).toInt() }
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Zerar inventário?")
                    .setMessage("Isso vai apagar todas as peças salvas. Exporte um backup antes se quiser guardar.")
                    .setPositiveButton("Zerar tudo") { _, _ ->
                        BrickStore.clearAll(this@MainActivity)
                        items.clear()
                        refreshUi()
                        Toast.makeText(this@MainActivity, "Inventário zerado!", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
        }
        listContainer.addView(btnReset)

        val appVersion = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"
        } catch (_: Exception) {
            "1.0"
        }
        listContainer.addView(TextView(this).apply {
            text = "BrickScan • v$appVersion"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(rowSub)
            setPadding(0, (18 * density).toInt(), 0, (16 * density).toInt())
        })
    }

    private fun showManualAddDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val etId = android.widget.EditText(this).apply {
            hint = "Código da peça (ex: 3001)"
        }
        val etName = android.widget.EditText(this).apply {
            hint = "Nome (ex: Brick 2x4)"
        }
        val etQty = android.widget.EditText(this).apply {
            hint = "Quantidade (padrão: 1)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        layout.addView(etId)
        layout.addView(etName)
        layout.addView(etQty)

        AlertDialog.Builder(this)
            .setTitle("Adicionar peça manual")
            .setView(layout)
            .setPositiveButton("Salvar") { _, _ ->
                val id = etId.text.toString().trim()
                val name = etName.text.toString().trim().ifEmpty { "Peça $id" }
                val qty = etQty.text.toString().trim().toIntOrNull()?.coerceAtLeast(1) ?: 1
                if (id.isNotEmpty()) {
                    items = BrickStore.addOrIncrement(
                        this,
                        BrickItem(
                            id = id,
                            name = name,
                            type = "part",
                            category = "Manual",
                            quantity = qty,
                            addedAt = System.currentTimeMillis(),
                            externalUrl = "https://rebrickable.com/parts/$id/"
                        )
                    )
                    refreshUi()
                    Toast.makeText(this, "+$qty $name adicionada!", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun openSetsSearch() {
        val topPart = items.maxByOrNull { it.quantity }
        val url = if (topPart != null) {
            "https://rebrickable.com/parts/${topPart.id}/"
        } else {
            "https://rebrickable.com/sets/"
        }
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    private fun checkForUpdate() {
        Toast.makeText(this, "Verificando atualização…", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val conn = URL("https://api.github.com/repos/AndreFranciscoLeme/BrickScan/releases/latest")
                    .openConnection() as HttpURLConnection
                conn.setRequestProperty("User-Agent", "BrickScanApp")
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                if (conn.responseCode != 200) {
                    runOnUiThread {
                        Toast.makeText(this, "Você já está na versão mais recente.", Toast.LENGTH_SHORT).show()
                    }
                    return@thread
                }
                val json = JSONObject(conn.inputStream.bufferedReader().readText())
                val tag = json.optString("tag_name", "").removePrefix("v")
                val current = packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"
                val assets = json.optJSONArray("assets")
                var apkUrl = json.optString("html_url", "")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        if (a.optString("name").endsWith(".apk")) {
                            apkUrl = a.optString("browser_download_url")
                            break
                        }
                    }
                }
                runOnUiThread {
                    if (tag.isNotEmpty() && tag != current) {
                        AlertDialog.Builder(this)
                            .setTitle("Nova versão: v$tag")
                            .setMessage("Você está na v$current. Deseja baixar a v$tag?")
                            .setPositiveButton("Baixar e instalar") { _, _ ->
                                downloadAndInstallApk(apkUrl, tag)
                            }
                            .setNegativeButton("Agora não", null)
                            .show()
                    } else {
                        Toast.makeText(this, "Você já está na última versão (v$current)!", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (_: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Erro ao verificar atualização.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun downloadAndInstallApk(apkUrl: String, tag: String) {
        val dlg = AlertDialog.Builder(this)
            .setTitle("Baixando v$tag…")
            .setMessage("Aguarde alguns segundos…")
            .setCancelable(false)
            .show()

        thread {
            try {
                val outFile = File(cacheDir, "brickscan-update.apk")
                if (outFile.exists()) outFile.delete()
                val conn = URL(apkUrl).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                conn.inputStream.use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }
                val apkUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", outFile)
                runOnUiThread {
                    dlg.dismiss()
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(apkUri, "application/vnd.android.package-archive")
                        addFlags(
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP
                        )
                    }
                    startActivity(intent)
                    finish()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    dlg.dismiss()
                    Toast.makeText(this, "Erro ao baixar: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
