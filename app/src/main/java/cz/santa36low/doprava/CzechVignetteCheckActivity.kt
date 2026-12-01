package cz.santa36low.doprava

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Color
import android.view.ViewGroup
import android.view.Gravity
import android.content.Intent
import android.net.Uri

class CzechVignetteCheckActivity : Activity() {
    private lateinit var statusView: TextView
    private lateinit var webView: WebView
    private var currentStatus = "UNKNOWN"
    private val plate by lazy { intent.getStringExtra(EXTRA_PLATE).orEmpty().trim() }
    private val registrationCountry by lazy { intent.getStringExtra(EXTRA_COUNTRY) ?: "CZ" }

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
            text = "Vyplňuji SPZ a stát registrace na oficiálním portálu…"
            textSize = 15f
            setTextColor(Color.DKGRAY)
            setPadding(0, 10, 0, 10)
        }
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            webChromeClient = WebChromeClient()
            addJavascriptInterface(ResultBridge(), "DopravaBridge")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return true
                    if (uri.host?.endsWith("edalnice.gov.cz") == true) return false
                    return true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (url?.let { Uri.parse(it).host?.endsWith("edalnice.gov.cz") } != true) {
                        showResult("UNKNOWN", "Nepodařilo se bezpečně ověřit doménu oficiálního portálu.")
                        return
                    }
                    injectPrefillAndCheck()
                }
            }
        }
        root.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(statusView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(webView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        if (plate.isBlank()) {
            showResult("UNKNOWN", "Chybí registrační značka vozidla.")
            webView.loadUrl("https://edalnice.gov.cz/en.html")
        } else {
            webView.loadUrl("https://edalnice.gov.cz/en.html")
        }
    }

    private fun injectPrefillAndCheck() {
        val safePlate = org.json.JSONObject.quote(plate)
        val safeCountry = org.json.JSONObject.quote(registrationCountry)
        val script = """
            (function() {
              const plate = $safePlate;
              const country = $safeCountry;
              const norm = s => (s || '').toString().toUpperCase().replace(/[^A-Z0-9]/g, '');
              const selects = Array.from(document.querySelectorAll('select'));
              let countrySelect = selects.find(s => Array.from(s.options).some(o =>
                (o.value || '').toUpperCase() === country || (o.text || '').toUpperCase().includes(country)
              ));
              const inputs = Array.from(document.querySelectorAll('input')).filter(i =>
                !i.disabled && i.type !== 'hidden' && i.type !== 'checkbox' && i.type !== 'radio'
              );
              let plateInput = inputs.find(i => /1P35010|license plate|registrační značka/i.test((i.placeholder || '') + ' ' + (i.getAttribute('aria-label') || '')));
              if (!plateInput) plateInput = inputs.find(i => i.type === 'text');
              if (!plateInput) {
                window.DopravaBridge.result('UNKNOWN', 'Formulář registrační značky se nepodařilo rozpoznat.');
                return;
              }
              plateInput.focus();
              plateInput.value = plate;
              plateInput.dispatchEvent(new Event('input', {bubbles:true}));
              plateInput.dispatchEvent(new Event('change', {bubbles:true}));
              if (countrySelect) {
                const option = Array.from(countrySelect.options).find(o =>
                  (o.value || '').toUpperCase() === country ||
                  (o.text || '').toUpperCase().includes(country)
                );
                if (option) {
                  countrySelect.value = option.value;
                  countrySelect.dispatchEvent(new Event('input', {bubbles:true}));
                  countrySelect.dispatchEvent(new Event('change', {bubbles:true}));
                }
              }
              const btn = Array.from(document.querySelectorAll('button, input[type=submit], [role=button]'))
                .find(b => /verify validity|ověřit platnost/i.test((b.innerText || b.value || b.getAttribute('aria-label') || '').trim()));
              if (!btn) {
                window.DopravaBridge.result('UNKNOWN', 'Tlačítko kontroly nebylo na portálu rozpoznáno. Kontrolu lze dokončit ručně na stránce.');
                return;
              }
              btn.click();
              let sent = false;
              const started = Date.now();
              const timer = setInterval(() => {
                if (sent) { clearInterval(timer); return; }
                const wanted = norm(plate);
                const nodes = Array.from(document.querySelectorAll('body *')).filter(el => {
                  if (!el.children.length) return false;
                  const t = (el.innerText || '').trim();
                  return t.length > 0 && t.length < 1200 && norm(t).includes(wanted);
                });
                let resultText = '';
                for (const node of nodes) {
                  let el = node;
                  for (let depth = 0; depth < 4 && el; depth++, el = el.parentElement) {
                    const t = (el.innerText || '').trim();
                    const low = t.toLocaleLowerCase();
                    const hasPositive = /has a valid electronic vignette|valid electronic vignette for|is exempt from the toll|vehicle is exempt|je osvobozen|má platnou elektronickou dálniční známku/i.test(t);
                    const hasNegative = /does not have a valid electronic vignette|no valid electronic vignette|vignette is not valid|nemá platnou elektronickou dálniční známku|nemá platnou známku/i.test(t);
                    if (norm(t).includes(wanted) && (hasPositive || hasNegative)) {
                      resultText = t;
                      if (hasNegative) {
                        sent = true;
                        window.DopravaBridge.result('INVALID', t);
                      } else {
                        sent = true;
                        window.DopravaBridge.result('VALID', t);
                      }
                      break;
                    }
                  }
                  if (sent) break;
                }
                if (!sent && Date.now() - started > 25000) {
                  sent = true;
                  window.DopravaBridge.result('UNKNOWN', 'Portál neposkytl jednoznačný výsledek pro tuto SPZ. Výsledek zkontroluj přímo na stránce.');
                }
              }, 1000);
            })();
        """.trimIndent()
        webView.evaluateJavascript(script, null)
    }

    private inner class ResultBridge {
        @JavascriptInterface
        fun result(status: String, detail: String) {
            runOnUiThread { showResult(status, detail) }
        }
    }

    private fun showResult(status: String, detail: String) {
        currentStatus = status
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
        webView.removeJavascriptInterface("DopravaBridge")
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PLATE = "plate"
        const val EXTRA_COUNTRY = "registration_country"
    }
}
