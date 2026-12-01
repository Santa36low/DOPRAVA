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
                        val uri = Uri.parse(destination.portal)
                        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = blue)
                ) { Text("Otevřít oficiální ověření") }
                Text("Na oficiálním webu zkontroluj SPZ ${vehicle.plate} a stát registrace ${vehicle.countryCode}. Aplikace zatím výsledek z webu automaticky nepřebírá, proto ho nebude označovat jako platný ani neplatný.")
            }
        }
        if (error.isNotBlank()) Text(error, color = Color(0xFFB3261E))
        Text("Podporované země: ČR, Slovensko, Rakousko, Maďarsko, Slovinsko, Rumunsko, Bulharsko a Švýcarsko.", style = MaterialTheme.typography.bodySmall)
    }
}
