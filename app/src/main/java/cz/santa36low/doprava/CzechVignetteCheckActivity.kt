package cz.santa36low.doprava

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Color
import android.view.ViewGroup
import android.view.Gravity
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class CzechVignetteCheckActivity : Activity() {
    private lateinit var statusView: TextView
    private lateinit var webView: WebView
    private val handler = Handler(Looper.getMainLooper())
    private var pollingStartedAt = 0L
    private var finished = false
    private var formSubmitted = false
    private val plate by lazy { intent.getStringExtra(EXTRA_PLATE).orEmpty().trim() }
    private val registrationCountry by lazy { intent.getStringExtra(EXTRA_COUNTRY) ?: "CZ" }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (finished || !::webView.isInitialized) return
            val script = """
                (function() {
                  const norm = s => (s || '').toString().toUpperCase().replace(/[^A-Z0-9]/g, '');
                  const wanted = norm(${JSONObject.quote(plate)});
                  const regions = Array.from(document.querySelectorAll(
                    '[role=alert], [class*=result i], [id*=result i], [class*=status i], [id*=status i], [class*=notification i], [class*=feedback i]'
                  ));
                  for (const el of regions) {
                    const t = (el.innerText || el.textContent || '').trim();
                    if (!t || t.length > 1200 || !norm(t).includes(wanted)) continue;
                    const negative = /does not have a valid electronic vignette|no valid electronic vignette|vignette is not valid|nemá platnou elektronickou dálniční známku|nemá platnou známku/i.test(t);
                    const positive = /has a valid electronic vignette|is exempt from the toll|vehicle is exempt|je osvobozen|má platnou elektronickou dálniční známku/i.test(t);
                    if (negative) return {status:'INVALID', detail:t};
                    if (positive) return {status:'VALID', detail:t};
                  }
                  return {status:'PENDING', detail:''};
                })();
            """.trimIndent()
            webView.evaluateJavascript(script) { raw ->
                if (finished) return@evaluateJavascript
                try {
                    val result = JSONObject(raw ?: "{}")
                    val status = result.optString("status", "PENDING")
                    if (status == "VALID" || status == "INVALID") {
                        showResult(status, result.optString("detail"))
                        return@evaluateJavascript
                    }
                } catch (_: Exception) { }
                if (System.currentTimeMillis() - pollingStartedAt >= 30_000L) {
                    showResult("UNKNOWN", "Oficiální portál neposkytl rozpoznatelný jednoznačný výsledek. Zkontroluj prosím výsledek přímo na stránce.")
                } else {
                    handler.postDelayed(this, 1000L)
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 8)
            setBackgroundColor(Color.WHITE)
        }
        val title = TextView(this).apply {
            text = "Ověření české dálniční známky"
            textSize = 20f
            setTextColor(Color.rgb(16, 43, 70))
            gravity = Gravity.CENTER_VERTICAL
        }
        statusView = TextView(this).apply {
            text = "Připravuji kontrolu na oficiálním portálu…"
            textSize = 15f
            setTextColor(Color.DKGRAY)
            setPadding(0, 10, 0, 10)
        }
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return true
                    return !(uri.host == "edalnice.gov.cz" || uri.host?.endsWith(".edalnice.gov.cz") == true)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (url?.let { val host = Uri.parse(it).host; host == "edalnice.gov.cz" || host?.endsWith(".edalnice.gov.cz") == true } != true) {
                        showResult("UNKNOWN", "Nepodařilo se bezpečně ověřit doménu oficiálního portálu.")
                    } else {
                        injectPrefillAndCheck()
                    }
                }
            }
        }
        root.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(statusView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(webView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        if (plate.isBlank()) showResult("UNKNOWN", "Chybí registrační značka vozidla.")
        webView.loadUrl("https://edalnice.gov.cz/en.html")
    }

    private fun injectPrefillAndCheck() {
        if (plate.isBlank() || finished || formSubmitted) return
        val aliases = when (registrationCountry.uppercase(Locale.ROOT)) {
            "CZ" -> listOf("Czech Republic", "Czechia", "Česká republika", "Česko")
            "SK" -> listOf("Slovakia", "Slovensko")
            "AT" -> listOf("Austria", "Rakousko", "Österreich")
            "HU" -> listOf("Hungary", "Maďarsko", "Magyarország")
            "SI" -> listOf("Slovenia", "Slovinsko", "Slovenija")
            "RO" -> listOf("Romania", "Rumunsko", "România")
            "BG" -> listOf("Bulgaria", "Bulharsko", "България")
            "CH" -> listOf("Switzerland", "Švýcarsko", "Schweiz", "Suisse")
            else -> emptyList()
        }
        val names = (aliases + listOf(
            Locale("en", registrationCountry).displayCountry,
            Locale("cs", registrationCountry).displayCountry
        )).filter { it.isNotBlank() }.distinct()
        val safePlate = JSONObject.quote(plate)
        val safeCountry = JSONObject.quote(registrationCountry)
        val safeNames = JSONArray(names).toString()
        val script = """
            (function() {
              const plate = $safePlate;
              const country = $safeCountry;
              const countryNames = $safeNames.map(x => x.toLocaleLowerCase());
              const selects = Array.from(document.querySelectorAll('select'));
              const countrySelect = selects.find(s => Array.from(s.options).some(o =>
                (o.value || '').toUpperCase() === country ||
                countryNames.some(n => (o.text || '').toLocaleLowerCase().includes(n))
              ));
              const inputs = Array.from(document.querySelectorAll('input')).filter(i =>
                !i.disabled && i.type !== 'hidden' && i.type !== 'checkbox' && i.type !== 'radio'
              );
              let plateInput = inputs.find(i => /1P35010|license plate|registrační značka/i.test((i.placeholder || '') + ' ' + (i.getAttribute('aria-label') || '')));
              if (!plateInput) plateInput = inputs.find(i => i.type === 'text');
              if (!plateInput || !countrySelect) return false;
              const option = Array.from(countrySelect.options).find(o =>
                (o.value || '').toUpperCase() === country ||
                countryNames.some(n => (o.text || '').toLocaleLowerCase().includes(n))
              );
              if (!option) return false;
              plateInput.focus();
              plateInput.value = plate;
              plateInput.dispatchEvent(new Event('input', {bubbles:true}));
              plateInput.dispatchEvent(new Event('change', {bubbles:true}));
              countrySelect.value = option.value;
              countrySelect.dispatchEvent(new Event('input', {bubbles:true}));
              countrySelect.dispatchEvent(new Event('change', {bubbles:true}));
              const btn = Array.from(document.querySelectorAll('button, input[type=submit], [role=button]'))
                .find(b => /verify validity|ověřit platnost/i.test((b.innerText || b.value || b.getAttribute('aria-label') || '').trim()));
              if (!btn) return false;
              btn.click();
              return true;
            })();
        """.trimIndent()
        webView.evaluateJavascript(script) { raw ->
            if (finished) return@evaluateJavascript
            if (raw == "true") {
                formSubmitted = true
                statusView.text = "Kontrola odeslána na oficiální portál. Čekám na potvrzený výsledek…"
                pollingStartedAt = System.currentTimeMillis()
                handler.removeCallbacks(pollRunnable)
                handler.postDelayed(pollRunnable, 1500L)
            } else {
                statusView.text = "Formulář se nepodařilo automaticky vyplnit. Vyplň jej prosím ručně; výsledek pro zadanou SPZ se pokusím rozpoznat.";
                pollingStartedAt = System.currentTimeMillis();
                handler.removeCallbacks(pollRunnable);
                handler.postDelayed(pollRunnable, 1000L);
            }
        }
    }

    private fun showResult(status: String, detail: String) {
        finished = status != "PENDING"
        handler.removeCallbacks(pollRunnable)
        val label = when (status) {
            "VALID" -> "Aktivní"
            "INVALID" -> "Neaktivní"
            else -> "Nelze ověřit"
        }
        statusView.text = "$label\n$detail"
        statusView.setTextColor(
            when (status) {
                "VALID" -> Color.rgb(27, 115, 64)
                "INVALID" -> Color.rgb(179, 38, 30)
                else -> Color.DKGRAY
            }
        )
    }

    override fun onDestroy() {
        handler.removeCallbacks(pollRunnable)
        if (::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PLATE = "plate"
        const val EXTRA_COUNTRY = "registration_country"
    }
}
