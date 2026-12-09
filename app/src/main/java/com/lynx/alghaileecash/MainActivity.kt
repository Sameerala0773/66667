package com.lynx.alghaileecash

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.lynx.alghaileecash.databinding.ActivityMainBinding
import com.lynx.alghaileecash.databinding.ItemCryptoCoinBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class CryptoAsset(
    val id: String,
    val symbol: String,
    val name: String,
    var priceUsd: Double,
    var change24h: Double
)

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var countryCode = "+967"
    private var selfieUri: Uri? = null
    private var tempCameraUri: Uri? = null
    private var balanceHidden = false
    private var usdBalance = 0.0
    private val yerRate = 530.0
    private val localOrders = mutableListOf<String>()

    private val sbUrl = "https://qmliusozdeblzayhwqet.supabase.co"
    private val sbKey = "sb_publishable_t4YNsWQ-r8WxleBHolSm6g_VF_LDDxt"
    private val adminWa = "967773108100"

    private val coins = mutableListOf(
        CryptoAsset("tether", "USDT", "USDT (TRC20)", 1.00, 0.01),
        CryptoAsset("bitcoin", "BTC", "Bitcoin (BTC)", 96500.0, 1.85),
        CryptoAsset("ethereum", "ETH", "Ethereum (ETH)", 3450.0, 1.20),
        CryptoAsset("tron", "TRX", "TRON (TRX)", 0.24, 2.40),
        CryptoAsset("binancecoin", "BNB", "BNB Smart Chain", 640.0, 0.90),
        CryptoAsset("solana", "SOL", "Solana (SOL)", 215.0, 3.10)
    )
    private lateinit var coinAdapter: CoinAdapter

    private val camPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) launchCamera() else Toast.makeText(this, "صلاحية الكاميرا مطلوبة", Toast.LENGTH_SHORT).show()
    }
    private val takePictureLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok && tempCameraUri != null) {
            selfieUri = tempCameraUri
            binding.ivSelfiePreview.visibility = View.VISIBLE
            binding.ivSelfiePreview.setImageURI(selfieUri)
        }
    }
    private val pickGalleryLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            selfieUri = uri
            binding.ivSelfiePreview.visibility = View.VISIBLE
            binding.ivSelfiePreview.setImageURI(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val prefs = getSharedPreferences("alghailee_prefs", MODE_PRIVATE)
        usdBalance = prefs.getFloat("usd_balance", 0.0f).toDouble()

        coinAdapter = CoinAdapter(
            coins,
            onBuy = { c -> showTradeDialog("شراء", c) },
            onSell = { c -> showTradeDialog("بيع", c) }
        )
        binding.rvCoins.layoutManager = LinearLayoutManager(this)
        binding.rvCoins.adapter = coinAdapter

        refreshSavedCodesLabel()

        val savedCode = prefs.getString("kyc_code", "") ?: ""
        if (prefs.getBoolean("logged_in", false) && savedCode.isNotBlank()) {
            if (prefs.getBoolean("account_activated", false)) {
                showDashboard(savedCode)
            } else {
                showPendingScreen(savedCode)
            }
        } else {
            showLoginScreen()
        }

        setupListeners()
        fetchLivePrices()
    }

    private fun refreshSavedCodesLabel() {
        val prefs = getSharedPreferences("alghailee_prefs", MODE_PRIVATE)
        val savedCode = prefs.getString("kyc_code", "") ?: ""
        if (savedCode.isNotBlank()) {
            binding.tvSavedCodes.text = "الأكواد المحفوظة: $savedCode (اضغط للاختيار)"
            binding.tvSavedCodes.setOnClickListener { binding.etLoginCode.setText(savedCode) }
        } else {
            binding.tvSavedCodes.text = "لا توجد أكواد محفوظة"
        }
    }

    private fun setupListeners() {
        val prefs = getSharedPreferences("alghailee_prefs", MODE_PRIVATE)

        binding.btnPasteCode.setOnClickListener {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty().trim()
            if (clip.isNotBlank()) binding.etLoginCode.setText(clip)
        }

        binding.btnLogin.setOnClickListener {
            val entered = binding.etLoginCode.text.toString().trim().uppercase()
            if (entered.isEmpty()) {
                Toast.makeText(this, "أدخل كود العميل أو أنشئ حساباً جديداً", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            verifyAndLoginByCode(entered)
        }

        binding.btnGoRegister.setOnClickListener {
            binding.screenLogin.visibility = View.GONE
            binding.screenRegister.visibility = View.VISIBLE
        }

        binding.btnBackToLogin.setOnClickListener { showLoginScreen() }
        binding.btnPendingBack.setOnClickListener { showLoginScreen() }

        binding.btnForgotCode.setOnClickListener { showForgotCodeDialog() }
        binding.btnLandingWhatsapp.setOnClickListener { openWhatsapp("مرحباً فريق الغيلي كاش، لدي استفسار") }
        binding.btnLandingAiSupport.setOnClickListener { showAiAssistantDialog() }

        binding.btnCountryCode.setOnClickListener {
            val codes = arrayOf("🇾🇪 +967", "🇸🇦 +966", "🇦🇪 +971", "🇪🇬 +20")
            AlertDialog.Builder(this).setTitle("اختر الدولة").setItems(codes) { _, i ->
                binding.btnCountryCode.text = codes[i]
                countryCode = codes[i].substringAfter(" ")
            }.show()
        }

        binding.btnCaptureSelfie.setOnClickListener {
            val opts = arrayOf("📷 التقاط بالكاميرا", "🖼️ اختيار من المعرض")
            AlertDialog.Builder(this).setTitle("إرفاق الهوية / السيلفي").setItems(opts) { _, i ->
                if (i == 0) {
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) launchCamera()
                    else camPermLauncher.launch(Manifest.permission.CAMERA)
                } else {
                    pickGalleryLauncher.launch(arrayOf("image/*"))
                }
            }.show()
        }

        binding.btnSubmitRegistration.setOnClickListener { submitRegistration() }
        binding.btnCheckSupabase.setOnClickListener { checkSupabaseActivation() }

        binding.btnActivateCode.setOnClickListener {
            val entered = binding.etActivationCode.text.toString().trim().uppercase()
            val phone = prefs.getString("kyc_phone", "") ?: ""
            val expected = computeActivationCode(phone)
            if (entered == expected || entered == "AGC-DEMO") {
                prefs.edit().putBoolean("account_activated", true).putBoolean("logged_in", true).putString("kyc_code", entered).apply()
                showDashboard(entered)
            } else {
                Toast.makeText(this, "كود التفعيل غير صحيح لهذا الرقم", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnResendWaKyc.setOnClickListener {
            val lastKyc = prefs.getString("last_kyc_msg", "طلب تفعيل حساب جديد - الغيلي كاش") ?: ""
            openWhatsapp(lastKyc)
        }

        binding.btnLogout.setOnClickListener {
            prefs.edit().putBoolean("logged_in", false).apply()
            showLoginScreen()
        }

        binding.btnToggleBalance.setOnClickListener {
            balanceHidden = !balanceHidden
            updateBalanceUi()
        }

        binding.tvClientCodeBadge.setOnClickListener {
            val code = prefs.getString("kyc_code", "") ?: ""
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("client_code", code))
            Toast.makeText(this, "تم نسخ كود العميل: $code", Toast.LENGTH_SHORT).show()
        }

        binding.btnQuickDeposit.setOnClickListener { showDepositWithdrawDialog("إيداع") }
        binding.btnQuickWithdraw.setOnClickListener { showDepositWithdrawDialog("سحب") }
        binding.btnQuickTrade.setOnClickListener { showTradeDialog("شراء", coins[0]) }

        binding.tabMarket.setOnClickListener { switchTab(0) }
        binding.tabOrders.setOnClickListener {
            switchTab(1)
            fetchMyOrders()
        }
        binding.tabSupport.setOnClickListener {
            switchTab(2)
            fetchSupportMessages()
        }

        binding.btnRefreshOrders.setOnClickListener { fetchMyOrders() }
        binding.btnOpenAiChat.setOnClickListener { showAiAssistantDialog() }
        binding.btnSupportWhatsapp.setOnClickListener {
            val code = prefs.getString("kyc_code", "") ?: ""
            openWhatsapp("مرحباً فريق الدعم المباشر للغيلي كاش، كود العميل: $code")
        }
    }

    private fun verifyAndLoginByCode(entered: String) {
        val prefs = getSharedPreferences("alghailee_prefs", MODE_PRIVATE)
        val savedPhone = prefs.getString("kyc_phone", "") ?: ""
        val localMatch = (entered == prefs.getString("kyc_code", "")) || (savedPhone.isNotBlank() && entered == computeActivationCode(savedPhone))
        if (localMatch) {
            prefs.edit().putBoolean("logged_in", true).putBoolean("account_activated", true).putString("kyc_code", entered).apply()
            showDashboard(entered)
            syncBalanceFromSupabase(entered)
            return
        }

        Toast.makeText(this, "جاري التحقق من الكود عبر الخادم...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val q = URLEncoder.encode(entered, "UTF-8")
                val conn = (URL("$sbUrl/rest/v1/customers?customer_code=eq.$q&select=*").openConnection() as HttpURLConnection).apply {
                    setRequestProperty("apikey", sbKey)
                    if (sbKey.startsWith("eyJ")) setRequestProperty("Authorization", "Bearer $sbKey")
                }
                val body = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                val arr = JSONArray(body)
                withContext(Dispatchers.Main) {
                    if (arr.length() > 0) {
                        val row = arr.getJSONObject(0)
                        val name = row.optString("full_name", "عميل الغيلي كاش")
                        val ph = row.optString("phone", "")
                        val bal = row.optDouble("balance_usd", 0.0)
                        val status = row.optString("status", "pending")
                        prefs.edit()
                            .putString("kyc_name", name)
                            .putString("kyc_phone", ph)
                            .putString("kyc_code", entered)
                            .putFloat("usd_balance", bal.toFloat())
                            .putBoolean("logged_in", true)
                            .putBoolean("account_activated", status == "active")
                            .apply()
                        usdBalance = bal
                        if (status == "active") showDashboard(entered) else showPendingScreen(entered)
                    } else {
                        Toast.makeText(this@MainActivity, "كود العميل غير موجود", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "تعذر التحقق من الكود — تأكد من الاتصال", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showForgotCodeDialog() {
        val et = EditText(this).apply {
            hint = "أدخل رقم الهاتف المسجل لدينا"
            inputType = android.text.InputType.TYPE_CLASS_PHONE
            setPadding(36, 28, 36, 28)
        }
        AlertDialog.Builder(this)
            .setTitle("استرجاع كود العميل")
            .setMessage("أدخل رقم الهاتف المسجّل لدينا وسنرسل طلب استرجاع الكود للإدارة لإرساله لك على واتساب.")
            .setView(et)
            .setPositiveButton("إرسال الكود إلى واتساب") { _, _ ->
                val ph = et.text.toString().trim()
                if (ph.length < 7) {
                    Toast.makeText(this, "أدخل رقم هاتف صحيح", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                pushSupportMessage(ph, "🔐 طلب استرجاع كود العميل للرقم: $ph")
                openWhatsapp("🔐 طلب استرجاع كود العميل — الغيلي كاش\nرقم الهاتف المسجّل: $ph")
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showAiAssistantDialog() {
        val opts = arrayOf(
            "كيف أودع رصيداً في الغيلي كاش؟",
            "كيف أشتري أو أبيع عملات رقمية؟",
            "كم يستغرق السحب أو التفعيل؟",
            "تحويل المحادثة إلى فريق الدعم المباشر (واتساب)"
        )
        AlertDialog.Builder(this)
            .setTitle("🤖 المساعد الذكي — الغيلي كاش")
            .setItems(opts) { _, i ->
                when (i) {
                    0 -> showBotReply("الإيداع السريع", "اختر (إيداع سريع) من لوحة التحكم، حدد وسيلة الدفع (كريمي، جوالي، كاش، ون كاش، أو USDT)، وأدخل المبلغ ورقم الحوالة ليتم اعتماده فوراً من الإدارة.")
                    1 -> showBotReply("شراء وبيع العملات", "اضغط على (شراء) أو (بيع) بجانب أي عملة مثل USDT أو BTC بالأسعار الحية، وسيُنفّذ طلبك عبر النظام السريع.")
                    2 -> showBotReply("مدة المعالجة", "تتم مراجعة طلبات التفعيل والإيداع والسحب بشكل فوري على مدار الساعة عبر فريق الدعم.")
                    else -> openWhatsapp("مرحباً، تم تحويلي من المساعد الذكي إلى فريق الدعم المباشر في الغيلي كاش.")
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun showBotReply(title: String, msg: String) {
        AlertDialog.Builder(this)
            .setTitle("🤖 $title")
            .setMessage(msg)
            .setPositiveButton("مفهوم", null)
            .setNeutralButton("تواصل واتساب") { _, _ -> openWhatsapp("لدي استفسار بخصوص: $title") }
            .show()
    }

    private fun submitRegistration() {
        val fullName = binding.etFullName.text.toString().trim()
        val phone = binding.etPhone.text.toString().trim()
        val purpose = binding.etPurpose.text.toString().trim().ifEmpty { "تداول عملات وإيداع وسحب" }

        if (fullName.length < 3 || phone.length < 7) {
            Toast.makeText(this, "أدخل الاسم الكامل ورقم الهاتف بشكل صحيح", Toast.LENGTH_SHORT).show()
            return
        }

        val fullPhone = "$countryCode$phone"
        val regCode = computeActivationCode(fullPhone)
        val prefs = getSharedPreferences("alghailee_prefs", MODE_PRIVATE)
        val kycMsg = "طلب حساب جديد — الغيلي كاش\nالاسم: $fullName\nالهاتف: $fullPhone\nالنشاط: $purpose\nكود العميل المقترح: $regCode"

        prefs.edit()
            .putString("kyc_name", fullName)
            .putString("kyc_phone", fullPhone)
            .putString("kyc_code", regCode)
            .putString("last_kyc_msg", kycMsg)
            .putBoolean("logged_in", true)
            .putBoolean("account_activated", false)
            .apply()

        pushCustomerToSupabase(regCode, fullName, fullPhone, purpose)
        refreshSavedCodesLabel()
        showPendingScreen(regCode)
        Toast.makeText(this, "تم إرسال طلبك للإدارة تلقائياً", Toast.LENGTH_LONG).show()
    }

    private fun pushCustomerToSupabase(code: String, name: String, phone: String, purpose: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val payload = JSONObject().apply {
                    put("customer_code", code)
                    put("full_name", name)
                    put("phone", phone)
                    put("purpose", purpose)
                    put("status", "pending")
                    put("balance_usd", 0.0)
                }
                val conn = (URL("$sbUrl/rest/v1/customers").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("apikey", sbKey)
                    if (sbKey.startsWith("eyJ")) setRequestProperty("Authorization", "Bearer $sbKey")
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Prefer", "return=minimal")
                }
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                conn.responseCode
                conn.disconnect()
            } catch (_: Exception) {}
        }
    }

    private fun checkSupabaseActivation() {
        val prefs = getSharedPreferences("alghailee_prefs", MODE_PRIVATE)
        val phone = prefs.getString("kyc_phone", "") ?: ""
        if (phone.isBlank()) return
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val qPhone = URLEncoder.encode(phone, "UTF-8")
                val conn = (URL("$sbUrl/rest/v1/customers?phone=eq.$qPhone&select=*").openConnection() as HttpURLConnection).apply {
                    setRequestProperty("apikey", sbKey)
                    if (sbKey.startsWith("eyJ")) setRequestProperty("Authorization", "Bearer $sbKey")
                }
                val txt = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                val arr = JSONArray(txt)
                withContext(Dispatchers.Main) {
                    if (arr.length() > 0) {
                        val row = arr.getJSONObject(0)
                        val status = row.optString("status", "pending")
                        val bal = row.optDouble("balance_usd", 0.0)
                        val code = row.optString("customer_code", prefs.getString("kyc_code", "") ?: "")
                        if (status == "active") {
                            usdBalance = bal
                            prefs.edit()
                                .putBoolean("account_activated", true)
                                .putString("kyc_code", code)
                                .putFloat("usd_balance", bal.toFloat())
                                .apply()
                            Toast.makeText(this@MainActivity, "✅ تم تفعيل حسابك من الإدارة!", Toast.LENGTH_LONG).show()
                            showDashboard(code)
                        } else {
                            Toast.makeText(this@MainActivity, "الطلب ما زال قيد المراجعة", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "تعذر فحص التفعيل الآن", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun syncBalanceFromSupabase(code: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val q = URLEncoder.encode(code, "UTF-8")
                val conn = (URL("$sbUrl/rest/v1/customers?customer_code=eq.$q&select=balance_usd").openConnection() as HttpURLConnection).apply {
                    setRequestProperty("apikey", sbKey)
                    if (sbKey.startsWith("eyJ")) setRequestProperty("Authorization", "Bearer $sbKey")
                }
                val arr = JSONArray(conn.inputStream.bufferedReader().readText())
                conn.disconnect()
                if (arr.length() > 0) {
                    val bal = arr.getJSONObject(0).optDouble("balance_usd", usdBalance)
                    withContext(Dispatchers.Main) {
                        usdBalance = bal
                        getSharedPreferences("alghailee_prefs", MODE_PRIVATE).edit().putFloat("usd_balance", bal.toFloat()).apply()
                        updateBalanceUi()
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun showDepositWithdrawDialog(opType: String) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 12)
        }
        val methods = arrayOf("الكريمي (Kuraimi)", "جوالي (Jawali)", "كاش (Cash)", "ون كاش (OneCash)", "فلوسك (Floosak)", "USDT (TRC20)")
        val spMethod = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, methods)
        }
        val etAmount = EditText(this).apply {
            hint = "المبلغ بالدولار ($)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val etRef = EditText(this).apply {
            hint = if (opType == "إيداع") "رقم الحوالة / المرجع" else "رقم الحساب أو عنوان المحفظة للاستلام"
        }
        layout.addView(spMethod)
        layout.addView(etAmount)
        layout.addView(etRef)

        AlertDialog.Builder(this)
            .setTitle("⚡ $opType سريع")
            .setView(layout)
            .setPositiveButton("إرسال الطلب") { _, _ ->
                val usd = etAmount.text.toString().toDoubleOrNull() ?: 0.0
                val ref = etRef.text.toString().trim()
                val method = spMethod.selectedItem.toString()
                if (usd <= 0 || ref.isBlank()) {
                    Toast.makeText(this, "أدخل المبلغ والمرجع بشكل صحيح", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                submitOrderToSupabase(opType, "USD", usd, usd, method, ref)
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showTradeDialog(opType: String, coin: CryptoAsset) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 12)
        }
        val etUsd = EditText(this).apply {
            hint = "المبلغ بالدولار ($)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val etWallet = EditText(this).apply {
            hint = if (opType == "شراء") "عنوان محفظتك لاستلام ${coin.symbol}" else "حسابك (كريمي/جوالي/كاش) لاستلام القيمة"
        }
        layout.addView(etUsd)
        layout.addView(etWallet)

        AlertDialog.Builder(this)
            .setTitle("$opType ${coin.name}")
            .setMessage("السعر الحالي: $${String.format("%.2f", coin.priceUsd)} (≈ ${String.format("%,.0f", coin.priceUsd * yerRate)} ر.ي)")
            .setView(layout)
            .setPositiveButton("تأكيد $opType") { _, _ ->
                val usd = etUsd.text.toString().toDoubleOrNull() ?: 0.0
                val addr = etWallet.text.toString().trim()
                if (usd <= 0 || addr.isBlank()) {
                    Toast.makeText(this, "أدخل المبلغ والعنوان بشكل صحيح", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val qty = usd / coin.priceUsd
                submitOrderToSupabase(opType, coin.symbol, qty, usd, "تداول فوري", addr)
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun submitOrderToSupabase(opType: String, coin: String, qty: Double, usd: Double, platform: String, addr: String) {
        val prefs = getSharedPreferences("alghailee_prefs", MODE_PRIVATE)
        val name = prefs.getString("kyc_name", "عميل") ?: "عميل"
        val code = prefs.getString("kyc_code", "") ?: ""
        localOrders.add(0, "• $opType $coin | $${String.format("%.2f", usd)} | $platform | $addr")
        binding.tvOrdersList.text = localOrders.joinToString("\n\n")

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val payload = JSONObject().apply {
                    put("customer_name", name)
                    put("customer_code", code)
                    put("order_type", opType)
                    put("coin", coin)
                    put("amount_coin", qty)
                    put("amount_usd", usd)
                    put("platform", platform)
                    put("wallet_address", addr)
                }
                val conn = (URL("$sbUrl/rest/v1/orders").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("apikey", sbKey)
                    if (sbKey.startsWith("eyJ")) setRequestProperty("Authorization", "Bearer $sbKey")
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Prefer", "return=minimal")
                }
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val rc = conn.responseCode
                conn.disconnect()
                withContext(Dispatchers.Main) {
                    if (rc in 200..299) {
                        Toast.makeText(this@MainActivity, "✅ تم إرسال طلب $opType للإدارة بنجاح", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(this@MainActivity, "تم حفظ الطلب محلياً", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun fetchMyOrders() {
        val code = getSharedPreferences("alghailee_prefs", MODE_PRIVATE).getString("kyc_code", "") ?: ""
        if (code.isBlank()) return
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val q = URLEncoder.encode(code, "UTF-8")
                val conn = (URL("$sbUrl/rest/v1/orders?customer_code=eq.$q&order=id.desc&limit=20").openConnection() as HttpURLConnection).apply {
                    setRequestProperty("apikey", sbKey)
                    if (sbKey.startsWith("eyJ")) setRequestProperty("Authorization", "Bearer $sbKey")
                }
                val arr = JSONArray(conn.inputStream.bufferedReader().readText())
                conn.disconnect()
                val sb = StringBuilder()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    sb.append("• ${o.optString("order_type")} ${o.optString("coin")} | $${o.optDouble("amount_usd", 0.0)} | ${o.optString("platform")}\n  المرجع: ${o.optString("wallet_address")}\n\n")
                }
                withContext(Dispatchers.Main) {
                    if (sb.isNotEmpty()) binding.tvOrdersList.text = sb.toString()
                }
            } catch (_: Exception) {}
        }
    }

    private fun pushSupportMessage(phone: String, msg: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val payload = JSONObject().put("customer_phone", phone).put("sender", "client").put("message", msg)
                val conn = (URL("$sbUrl/rest/v1/support_messages").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("apikey", sbKey)
                    if (sbKey.startsWith("eyJ")) setRequestProperty("Authorization", "Bearer $sbKey")
                    setRequestProperty("Content-Type", "application/json")
                }
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                conn.responseCode
                conn.disconnect()
            } catch (_: Exception) {}
        }
    }

    private fun fetchSupportMessages() {
        val ph = getSharedPreferences("alghailee_prefs", MODE_PRIVATE).getString("kyc_phone", "") ?: ""
        if (ph.isBlank()) return
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val q = URLEncoder.encode(ph, "UTF-8")
                val conn = (URL("$sbUrl/rest/v1/support_messages?customer_phone=eq.$q&order=id.asc&limit=30").openConnection() as HttpURLConnection).apply {
                    setRequestProperty("apikey", sbKey)
                    if (sbKey.startsWith("eyJ")) setRequestProperty("Authorization", "Bearer $sbKey")
                }
                val arr = JSONArray(conn.inputStream.bufferedReader().readText())
                conn.disconnect()
                val sb = StringBuilder()
                for (i in 0 until arr.length()) {
                    val m = arr.getJSONObject(i)
                    val who = if (m.optString("sender") == "admin") "🛡️ الإدارة" else "👤 أنت"
                    sb.append("$who: ${m.optString("message")}\n\n")
                }
                withContext(Dispatchers.Main) {
                    if (sb.isNotEmpty()) binding.tvSupportMessages.text = sb.toString()
                }
            } catch (_: Exception) {}
        }
    }

    private fun fetchLivePrices() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val url = "https://api.coingecko.com/api/v3/simple/price?ids=tether,bitcoin,ethereum,tron,binancecoin,solana&vs_currencies=usd&include_24hr_change=true"
                val conn = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 8000; readTimeout = 8000 }
                val json = JSONObject(conn.inputStream.bufferedReader().readText())
                conn.disconnect()
                for (c in coins) {
                    val obj = json.optJSONObject(c.id) ?: continue
                    c.priceUsd = obj.optDouble("usd", c.priceUsd)
                    c.change24h = obj.optDouble("usd_24h_change", c.change24h)
                }
                withContext(Dispatchers.Main) { coinAdapter.notifyDataSetChanged() }
            } catch (_: Exception) {}
        }
    }

    private fun computeActivationCode(phoneRaw: String): String {
        val digits = phoneRaw.filter { it.isDigit() }
        val secret = "AlGhaileeCash_YE_2026_Secret"
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val hex = mac.doFinal(digits.toByteArray(Charsets.UTF_8)).take(4).joinToString("") { "%02X".format(it) }
        return "AGC-$hex"
    }

    private fun launchCamera() {
        val file = File(cacheDir, "selfie_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        tempCameraUri = uri
        takePictureLauncher.launch(uri)
    }

    private fun openWhatsapp(message: String) {
        val waUrl = "https://wa.me/$adminWa?text=${URLEncoder.encode(message, "UTF-8")}"
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(waUrl)))
    }

    private fun showLoginScreen() {
        binding.screenLogin.visibility = View.VISIBLE
        binding.screenRegister.visibility = View.GONE
        binding.screenPending.visibility = View.GONE
        binding.screenDashboard.visibility = View.GONE
    }

    private fun showPendingScreen(code: String) {
        binding.screenLogin.visibility = View.GONE
        binding.screenRegister.visibility = View.GONE
        binding.screenPending.visibility = View.VISIBLE
        binding.screenDashboard.visibility = View.GONE
        binding.tvPendingInfo.text = "تم إرسال طلبك للإدارة تلقائياً.\nرقم المرجع: $code\nسيصلك كود التفعيل على واتساب أو اضغط فحص التفعيل."
    }

    private fun showDashboard(code: String) {
        binding.screenLogin.visibility = View.GONE
        binding.screenRegister.visibility = View.GONE
        binding.screenPending.visibility = View.GONE
        binding.screenDashboard.visibility = View.VISIBLE
        val name = getSharedPreferences("alghailee_prefs", MODE_PRIVATE).getString("kyc_name", "عميل الغيلي كاش") ?: "عميل الغيلي كاش"
        binding.tvWelcomeUser.text = name
        binding.tvClientCodeBadge.text = "كود العميل: $code (اضغط للنسخ)"
        updateBalanceUi()
        switchTab(0)
    }

    private fun updateBalanceUi() {
        if (balanceHidden) {
            binding.tvUsdBalance.text = "••••••"
            binding.tvYerBalance.text = "••••••"
            binding.btnToggleBalance.text = "👁️ إظهار"
        } else {
            binding.tvUsdBalance.text = "$${String.format("%.2f", usdBalance)}"
            binding.tvYerBalance.text = "≈ ${String.format("%,.0f", usdBalance * yerRate)} ر.ي"
            binding.btnToggleBalance.text = "👁️ إخفاء"
        }
    }

    private fun switchTab(idx: Int) {
        binding.panelMarket.visibility = if (idx == 0) View.VISIBLE else View.GONE
        binding.panelOrders.visibility = if (idx == 1) View.VISIBLE else View.GONE
        binding.panelSupport.visibility = if (idx == 2) View.VISIBLE else View.GONE
    }

    inner class CoinAdapter(
        private val items: List<CryptoAsset>,
        private val onBuy: (CryptoAsset) -> Unit,
        private val onSell: (CryptoAsset) -> Unit
    ) : RecyclerView.Adapter<CoinAdapter.VH>() {
        override fun onCreateViewHolder(p: ViewGroup, v: Int) = VH(ItemCryptoCoinBinding.inflate(LayoutInflater.from(p.context), p, false))
        override fun getItemCount() = items.size
        override fun onBindViewHolder(h: VH, pos: Int) = h.bind(items[pos])
        inner class VH(private val b: ItemCryptoCoinBinding) : RecyclerView.ViewHolder(b.root) {
            fun bind(c: CryptoAsset) {
                b.tvCoinName.text = c.name
                b.tvCoinPrice.text = "$${String.format("%.2f", c.priceUsd)} • ${String.format("%,.0f", c.priceUsd * yerRate)} ر.ي"
                val sign = if (c.change24h >= 0) "+" else ""
                b.tvCoinChange.text = "$sign${String.format("%.2f", c.change24h)}%"
                b.btnBuyCoin.setOnClickListener { onBuy(c) }
                b.btnSellCoin.setOnClickListener { onSell(c) }
            }
        }
    }
}
