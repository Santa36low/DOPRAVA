package cz.santa36low.doprava

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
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

private data class TollCountry(val code: String, val name: String, val portal: String)

private fun countryFlag(code: String): String {
    val normalized = code.uppercase()
    if (normalized.length != 2 || normalized.any { it !in 'A'..'Z' }) return "🏳️"
    return normalized.map { char ->
        Character.toChars(0x1F1E6 + (char - 'A')).concatToString()
    }.joinToString("")
}

private val tollCountries = listOf(
    TollCountry("CZ", "Česká republika", "https://edalnice.gov.cz/en.html"),
    TollCountry("SK", "Slovensko", "https://eznamka.sk/selfcare/modification/select/select-vignettes/?operation=Check"),
    TollCountry("AT", "Rakousko", "https://evidenz.asfinag.at/en"),
    TollCountry("HU", "Maďarsko", "https://nemzetiutdij.hu/hu/query-valid-e-vignettes"),
    TollCountry("SI", "Slovinsko", "https://evinjeta.dars.si/selfcare/de/check-validity/request"),
    TollCountry("RO", "Rumunsko", "https://www.roviniete.ro/en"),
    TollCountry("BG", "Bulharsko", "https://web.bgtoll.bg/"),
    TollCountry("CH", "Švýcarsko", "https://via.admin.ch/shop/dashboard")
)

@Composable
fun TollManagerScreen(userId: String?, navy: Color, blue: Color) {
    val context = LocalContext.current
    var vehicles by remember(userId) { mutableStateOf<List<TollVehicle>>(emptyList()) }
    var loading by remember(userId) { mutableStateOf(userId != null) }
    var error by remember(userId) { mutableStateOf("") }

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

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Dálniční známky", style = MaterialTheme.typography.titleLarge, color = navy)
        Text("Kontrola je určena pouze pro vozidla do 3,5 t. Vozidlo a SPZ se načítají z tvého účtu.")

        if (userId == null) {
            Text("Pro použití této funkce se nejdříve přihlas a přidej vozidlo.")
        } else if (loading) {
            CircularProgressIndicator()
        } else if (vehicle == null) {
            Text("Nejdříve přidej vozidlo v nabídce Vozidla.")
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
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

            when {
                vehicle.weightTons <= 0.0 -> Text(
                    "Doplň u vozidla hmotnost. Bez ní nelze ověřit, že spadá do limitu 3,5 t.",
                    color = Color(0xFFB3261E)
                )
                vehicle.weightTons > 3.5 -> Text(
                    "Toto vozidlo má více než 3,5 t. Kontrola dálničních známek pro něj není dostupná.",
                    color = Color(0xFFB3261E)
                )
                vehicle.plate.isBlank() -> Text("Nejdříve doplň registrační značku vozidla.")
                else -> {
                    Text("Přehled zemí", style = MaterialTheme.typography.titleMedium, color = navy)
                    Text(
                        "Tlačítko Ověřit spustí dostupnou kontrolu pro vybranou zemi. Automatické vyhodnocení výsledku je zatím zapojené pouze pro Českou republiku; u ostatních zemí se otevře ověřovací portál.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(tollCountries, key = { it.code }) { country ->
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                                ) {
                                    Text(
                                        "${countryFlag(country.code)}  ${country.name}",
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                    Button(
                                        onClick = {
                                            if (country.code == "CZ") {
                                                context.startActivity(
                                                    Intent(context, CzechVignetteCheckActivity::class.java)
                                                        .putExtra(CzechVignetteCheckActivity.EXTRA_PLATE, vehicle.plate)
                                                        .putExtra(CzechVignetteCheckActivity.EXTRA_COUNTRY, vehicle.countryCode)
                                                )
                                            } else {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(country.portal)))
                                            }
                                        }
                                    ) {
                                        Text("Ověřit")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (error.isNotBlank()) Text(error, color = Color(0xFFB3261E))
        Text(
            "Platnost známky aplikace označí jako aktivní nebo neaktivní pouze tehdy, když dostane jednoznačné potvrzení z ověřovacího zdroje.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}
