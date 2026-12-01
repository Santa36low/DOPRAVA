package cz.santa36low.doprava

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebChromeClient
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.FirebaseFirestore

private data class TollVehicle(
    val id: String,
    val plate: String,
    val countryCode: String,
    val weightTons: Double,
    val selected: Boolean
)

private data class TollCountry(val code: String, val name: String, val portal: String, val note: String)

private val tollCountries = listOf(
    TollCountry("CZ", "Česká republika", "https://edalnice.gov.cz/en.html", "Oficiální kontrola platnosti podle státu registrace a SPZ."),
    TollCountry("SK", "Slovensko", "https://eznamka.sk/selfcare/modification/select/select-vignettes/?operation=Check", "Oficiální kontrola platnosti e-známky podle SPZ."),
    TollCountry("AT", "Rakousko", "https://shop.asfinag.at/en/", "Oficiální ASFINAG portál; vyhledej kontrolu platnosti digitální známky."),
    TollCountry("HU", "Maďarsko", "https://nemzetiutdij.hu/hu/query-valid-e-vignettes", "Oficiální dotaz na aktuálně platnou e-známku podle státu registrace a SPZ."),
    TollCountry("SI", "Slovinsko", "https://evinjeta.dars.si/selfcare/de/check-validity/request", "Oficiální DARS kontrola platnosti e-známky."),
    TollCountry("RO", "Rumunsko", "https://www.roviniete.ro/en", "Oficiální prodejní/ověřovací portál; dostupnost kontroly se může lišit."),
    TollCountry("BG", "Bulharsko", "https://web.bgtoll.bg/", "Oficiální BG Toll registr umožňuje kontrolu platnosti podle registrační značky."),
    TollCountry("CH", "Švýcarsko", "https://via.admin.ch/shop/dashboard", "Oficiální federální portál pro švýcarskou e-známku.")
)

@Composable
fun TollManagerScreen(userId: String?, navy: Color, blue: Color) {
    val context = LocalContext.current
    var vehicles by remember(userId) { mutableStateOf<List<TollVehicle>>(emptyList()) }
    var loading by remember(userId) { mutableStateOf(userId != null) }
    var error by remember(userId) { mutableStateOf("") }
    var selectedCountry by remember { mutableStateOf("CZ") }
    var automaticCheck by remember { mutableStateOf(false) }
    var checkStatus by remember { mutableStateOf("") }

    DisposableEffect(userId) {
        if (userId == null) {
            loading = false
            onDispose { }
        } else {
            val registration = FirebaseFirestore.getInstance()
                .collection("users").document(userId).collection("vehicles")
                .addSnapshotListener { snapshot, exception ->
                    if (exception != null) {
                        error = exception.localizedMessage ?: "Nepodařilo se načíst vozidla."
                        loading = false
                    } else if (snapshot != null) {
                        vehicles = snapshot.documents.map { doc ->
                            TollVehicle(
                                id = doc.id,
                                plate = doc.getString("plate").orEmpty(),
                                countryCode = doc.getString("registrationCountryCode") ?: "CZ",
                                weightTons = doc.getDouble("weightTons") ?: 0.0,
                                selected = doc.getBoolean("selected") == true
                            )
                        }
                        loading = false
                        error = ""
                    }
                }
            onDispose { registration.remove() }
        }
    }

    val vehicle = vehicles.firstOrNull { it.selected } ?: vehicles.firstOrNull()
    val destination = tollCountries.first { it.code == selectedCountry }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Dálniční známky", style = MaterialTheme.typography.titleLarge, color = navy)
        Text("Kontrola je určena pouze pro osobní vozidla do 3,5 t. Vozidlo a jeho SPZ se načítají z tvého účtu.")
        if (userId == null) {
            Text("Pro použití této funkce se nejdříve přihlas a přidej vozidlo.")
        } else if (loading) {
            CircularProgressIndicator()
        } else if (vehicle == null) {
            Text("Nejdříve přidej vozidlo v nabídce Vozidla.")
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("SPZ VYBRANÉHO VOZIDLA", style = MaterialTheme.typography.labelMedium, color = navy)
                Row(
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(vehicle.plate.ifBlank { "SPZ NENÍ VYPLNĚNA" }, style = MaterialTheme.typography.headlineLarge, color = blue)
                    IconButton(
                        onClick = {
                            if (vehicle.plate.isNotBlank()) {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("SPZ", vehicle.plate))
                                Toast.makeText(context, "SPZ zkopírována", Toast.LENGTH_SHORT).show()
                            }
                        },
                        enabled = vehicle.plate.isNotBlank()
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = "Kopírovat SPZ", tint = blue)
                    }
                }
                Text("Stát registrace: ${tollCountries.firstOrNull { it.code == vehicle.countryCode }?.name ?: vehicle.countryCode}")
                Text("Hmotnost: ${if (vehicle.weightTons > 0) "${vehicle.weightTons} t" else "neuvedena"}")
            }
            if (vehicle.weightTons <= 0.0) {
                Text("Doplň u vozidla hmotnost. Bez ní nelze ověřit, že spadá do limitu 3,5 t.", color = Color(0xFFB3261E))
            } else if (vehicle.weightTons > 3.5) {
                Text("Toto vozidlo má více než 3,5 t. Kontrola dálničních známek pro něj není dostupná.", color = Color(0xFFB3261E))
            } else {
                Text("Země, pro kterou chceš známku ověřit:", style = MaterialTheme.typography.titleMedium, color = navy)
                var expanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(destination.name)
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        tollCountries.forEach { country ->
                            DropdownMenuItem(text = { Text(country.name) }, onClick = { selectedCountry = country.code; expanded = false })
                        }
                    }
                }
                Text(destination.note)
                Button(
                    onClick = {
                        automaticCheck = true
                        checkStatus = "Pokus o automatické vyplnění kontroly…"
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = blue)
                ) { Text("Zkusit automaticky ověřit platnost") }
                Text("SPZ bude odeslána externí službě EuroPAMaut. U některých zemí nemusí jít o oficiální ověření.", style = MaterialTheme.typography.bodySmall)
                if (automaticCheck) {
                    Text(checkStatus, color = Color(0xFFB3261E))
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(540.dp),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                webChromeClient = WebChromeClient()
                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView, url: String?) {
                                        super.onPageFinished(view, url)
                                        val plateJson = org.json.JSONObject.quote(vehicle.plate)
                                        // EuroPAMaut expects the vehicle's registration country here,
                                        // not the destination country whose vignette is being checked.
                                        val registrationCodeJson = org.json.JSONObject.quote(vehicle.countryCode.uppercase())
                                        val registrationNameJson = org.json.JSONObject.quote(
                                            tollCountries.firstOrNull { it.code == vehicle.countryCode }?.name ?: vehicle.countryCode
                                        )
                                        val script = "(function(){var p=" + plateJson + ";var c=" + registrationCodeJson + ";var cn=" + registrationNameJson + ";" +
                                            "var n=function(s){return (s||'').toLowerCase()};" +
                                            "var a=Array.from(document.querySelectorAll('input:not([type=hidden])'));" +
                                            "var x=a.find(function(e){return /plate|kennzeichen|registration|license|number/i.test([e.placeholder,e.name,e.id,e.getAttribute('aria-label')].join(' '))})||a.find(function(e){return e.type==='text'});" +
                                            "if(x){var z=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;z.call(x,p);x.dispatchEvent(new Event('input',{bubbles:true}));x.dispatchEvent(new Event('change',{bubbles:true}));}" +
                                            "var s=Array.from(document.querySelectorAll('select'));var q=s.find(function(e){return Array.from(e.options).some(function(o){return (o.value||'').trim().toUpperCase()===c||n(o.text).trim()===n(cn).trim()})});" +
                                            "if(q){var o=Array.from(q.options).find(function(t){return (t.value||'').trim().toUpperCase()===c||n(t.text).trim()===n(cn).trim()});if(o){q.value=o.value;q.dispatchEvent(new Event('input',{bubbles:true}));q.dispatchEvent(new Event('change',{bubbles:true}))}}" +
                                            "var b=Array.from(document.querySelectorAll('button,input[type=submit]')).find(function(e){return /check|verify|search|start/i.test(e.innerText||e.value||'')});" +
                                            "if(x&&b){setTimeout(function(){b.click()},600);return 'SUBMITTED'}else{return 'NO_ACCESS'}" +
                                            "})()"
                                        view.evaluateJavascript(script) { result ->
                                            if (result == "\"NO_ACCESS\"") {
                                                checkStatus = "Nemáme přístup k automatické kontrole. Je potřeba ověřit ručně."
                                            } else if (result == "\"SUBMITTED\"") {
                                                checkStatus = "Kontrola byla odeslána. Výsledek sleduj na stránce; pokud se nezobrazí jednoznačný výsledek, ověř ručně."
                                            }
                                        }
                                    }
                                    override fun onReceivedError(view: WebView, request: android.webkit.WebResourceRequest, error: android.webkit.WebResourceError) {
                                        if (request.isForMainFrame) checkStatus = "Nemáme přístup k automatické kontrole. Je potřeba ověřit ručně."
                                    }
                                }
                                loadUrl("https://europamaut.com/en/check-plate")
                            }
                        },
                        update = { }
                    )
                    OutlinedButton(onClick = { automaticCheck = false }, modifier = Modifier.fillMaxWidth()) {
                        Text("Zavřít automatickou kontrolu")
                    }
                }
                OutlinedButton(
                    onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(destination.portal))) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Otevřít oficiální ruční ověření") }
                Text("Pokud se automatický pokus nespustí, je potřeba ověřit známku ručně. Aplikace nebude neověřený výsledek označovat jako platný ani neplatný.")
            }
        }
        if (error.isNotBlank()) Text(error, color = Color(0xFFB3261E))
        Text("Podporované země: ČR, Slovensko, Rakousko, Maďarsko, Slovinsko, Rumunsko, Bulharsko a Švýcarsko.", style = MaterialTheme.typography.bodySmall)
    }
}
