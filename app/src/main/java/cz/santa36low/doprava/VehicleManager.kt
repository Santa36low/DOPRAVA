package cz.santa36low.doprava

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source

private val registrationCountries = listOf(
    "CZ" to "Česká republika",
    "SK" to "Slovensko",
    "AT" to "Rakousko",
    "HU" to "Maďarsko",
    "SI" to "Slovinsko",
    "RO" to "Rumunsko",
    "BG" to "Bulharsko",
    "CH" to "Švýcarsko",
    "DE" to "Německo",
    "PL" to "Polsko",
    "IT" to "Itálie",
    "FR" to "Francie",
    "HR" to "Chorvatsko"
)

private fun registrationCountryName(code: String): String =
    registrationCountries.firstOrNull { it.first == code }?.second ?: code

private data class DriverVehicle(
    val id: String,
    val kind: String,
    val type: String,
    val plate: String,
    val registrationCountryCode: String,
    val weightTons: Double,
    val heightMeters: Double,
    val widthMeters: Double,
    val selected: Boolean
)

private fun com.google.firebase.firestore.DocumentSnapshot.toDriverVehicle(): DriverVehicle =
    DriverVehicle(
        id = id,
        kind = getString("kind").orEmpty(),
        type = getString("type").orEmpty(),
        plate = getString("plate").orEmpty(),
        registrationCountryCode = getString("registrationCountryCode") ?: "CZ",
        weightTons = getDouble("weightTons") ?: 0.0,
        heightMeters = getDouble("heightMeters") ?: 0.0,
        widthMeters = getDouble("widthMeters") ?: 0.0,
        selected = getBoolean("selected") == true
    )

@Composable
fun VehicleManagerScreen(userId: String?, navy: Color, blue: Color) {
    var vehicles by remember(userId) { mutableStateOf<List<DriverVehicle>>(emptyList()) }
    var loading by remember(userId) { mutableStateOf(userId != null) }
    var savingVehicle by remember(userId) { mutableStateOf(false) }
    var message by remember(userId) { mutableStateOf("") }
    var dialogOpen by remember(userId) { mutableStateOf(false) }
    var editingId by remember(userId) { mutableStateOf<String?>(null) }
    var kind by remember(userId) { mutableStateOf("") }
    var type by remember(userId) { mutableStateOf("") }
    var plate by remember(userId) { mutableStateOf("") }
    var registrationCountryCode by remember(userId) { mutableStateOf("CZ") }
    var countryMenuExpanded by remember(userId) { mutableStateOf(false) }
    var weightTons by remember(userId) { mutableStateOf("") }
    var heightMeters by remember(userId) { mutableStateOf("") }
    var widthMeters by remember(userId) { mutableStateOf("") }
    var deleting by remember(userId) { mutableStateOf<DriverVehicle?>(null) }
    var serverConfirmed by remember(userId) { mutableStateOf(false) }

    val collection = remember(userId) {
        userId?.let { uid ->
            FirebaseFirestore.getInstance().collection("users").document(uid).collection("vehicles")
        }
    }

    // Živý listener udržuje seznam aktuální a zároveň rozlišuje cache od serveru.
    DisposableEffect(collection) {
        if (collection == null) {
            loading = false
            onDispose { }
        } else {
            val registration = collection.addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                if (error != null) {
                    loading = false
                    message = "Chyba načítání vozidel z Firebase: ${error.localizedMessage ?: error.message ?: "neznámá chyba"}"
                } else if (snapshot != null) {
                    vehicles = snapshot.documents.map { it.toDriverVehicle() }.sortedBy { it.plate }
                    loading = false
                    if (!snapshot.metadata.isFromCache) {
                        serverConfirmed = true
                        if (!snapshot.metadata.hasPendingWrites()) {
                            if (message.startsWith("Načítám") || message.startsWith("Zobrazuji místní")) message = ""
                        }
                    } else if (!serverConfirmed && !snapshot.metadata.hasPendingWrites()) {
                        message = "Zobrazuji místní kopii. Čekám na ověření vozidel na serveru Firebase…"
                    }
                    if (snapshot.metadata.hasPendingWrites()) {
                        message = "Změny vozidel čekají na potvrzení serverem Firebase…"
                    }
                }
            }
            onDispose { registration.remove() }
        }
    }

    fun selectVehicle(vehicle: DriverVehicle) {
        val ref = collection ?: return
        val previous = vehicles
        vehicles = previous.map { it.copy(selected = it.id == vehicle.id) }
        message = "Ukládám výběr vozidla na server…"
        val batch = FirebaseFirestore.getInstance().batch()
        previous.forEach { item ->
            if (item.selected != (item.id == vehicle.id)) {
                batch.update(ref.document(item.id), "selected", item.id == vehicle.id)
            }
        }
        batch.commit()
            .addOnSuccessListener {
                ref.get(Source.SERVER)
                    .addOnSuccessListener { snapshot ->
                        vehicles = snapshot.documents.map { it.toDriverVehicle() }.sortedBy { it.plate }
                        message = "Vybrané vozidlo bylo potvrzeno serverem: ${vehicle.plate}"
                    }
                    .addOnFailureListener { error ->
                        message = "Výběr byl odeslán, ale server se nepodařilo ověřit: ${error.localizedMessage ?: "chyba"}"
                    }
            }
            .addOnFailureListener { error ->
                vehicles = previous
                message = "Výběr vozidla se nepodařil uložit do Firebase: ${error.localizedMessage ?: "chyba"}"
            }
    }

    if (userId == null) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Moje vozidla", style = MaterialTheme.typography.titleLarge, color = navy)
            Text("Nejdříve se přihlas. Vozidla se ukládají do Firebase pod tvůj uživatelský účet.")
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Moje vozidla", style = MaterialTheme.typography.titleLarge, color = navy)
        Text("Vozidla jsou oddělená podle přihlášeného účtu a načítají se přímo z Firebase. Zeleně je označené vybrané vozidlo.")
        Button(
            onClick = {
                editingId = null
                kind = ""
                type = ""
                plate = ""
                registrationCountryCode = "CZ"
                weightTons = ""
                heightMeters = ""
                widthMeters = ""
                dialogOpen = true
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = blue)
        ) { Text("Přidat vozidlo") }

        if (loading && vehicles.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        if (vehicles.isEmpty() && !loading) Text("Zatím nemáš přidané žádné vozidlo.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.heightIn(max = 440.dp)) {
            items(vehicles, key = { it.id }) { vehicle ->
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (vehicle.selected) Color(0xFFE1F3E5) else MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text(
                                vehicle.plate,
                                style = MaterialTheme.typography.titleLarge,
                                color = if (vehicle.selected) Color(0xFF16733A) else navy,
                                modifier = Modifier.weight(1f)
                            )
                            if (vehicle.selected) Text("VYBRÁNO", color = Color(0xFF16733A), style = MaterialTheme.typography.labelMedium)
                        }
                        Text("Druh: ${vehicle.kind}")
                        Text("Typ: ${vehicle.type}")
                        Text("Stát registrace: ${registrationCountryName(vehicle.registrationCountryCode)}")
                        if (vehicle.weightTons > 0 || vehicle.heightMeters > 0 || vehicle.widthMeters > 0) {
                            Text("Hmotnost: ${if (vehicle.weightTons > 0) vehicle.weightTons.toString() + " t" else "—"}  •  Výška: ${if (vehicle.heightMeters > 0) vehicle.heightMeters.toString() + " m" else "—"}  •  Šířka: ${if (vehicle.widthMeters > 0) vehicle.widthMeters.toString() + " m" else "—"}")
                        } else {
                            Text("Rozměry pro navigaci zatím nejsou vyplněné.")
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            if (!vehicle.selected) TextButton(onClick = { selectVehicle(vehicle) }) { Text("Vybrat", color = Color(0xFF16733A)) }
                            TextButton(onClick = {
                                editingId = vehicle.id
                                kind = vehicle.kind
                                type = vehicle.type
                                plate = vehicle.plate
                                registrationCountryCode = vehicle.registrationCountryCode
                                weightTons = if (vehicle.weightTons > 0) vehicle.weightTons.toString() else ""
                                heightMeters = if (vehicle.heightMeters > 0) vehicle.heightMeters.toString() else ""
                                widthMeters = if (vehicle.widthMeters > 0) vehicle.widthMeters.toString() else ""
                                dialogOpen = true
                            }) { Text("Upravit") }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { deleting = vehicle }) { Text("Smazat", color = Color(0xFFB3261E)) }
                        }
                    }
                }
            }
        }
        if (savingVehicle) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text("Ověřuji uložení vozidla na serveru Firebase…", color = navy)
            }
        }
        if (message.isNotBlank()) {
            Text(message, color = if (message.contains("nepodařilo") || message.contains("Chyba")) Color(0xFFB3261E) else navy)
        }
    }

    if (dialogOpen) {
        AlertDialog(
            onDismissRequest = { if (!savingVehicle) dialogOpen = false },
            title = { Text(if (editingId == null) "Přidat vozidlo" else "Upravit vozidlo") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = kind, onValueChange = { kind = it }, label = { Text("Druh vozidla") }, singleLine = true)
                    OutlinedTextField(value = type, onValueChange = { type = it }, label = { Text("Typ vozidla") }, singleLine = true)
                    OutlinedTextField(value = plate, onValueChange = { plate = it.uppercase() }, label = { Text("SPZ") }, singleLine = true)
                    Box {
                        OutlinedButton(onClick = { countryMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("Stát registrace: ${registrationCountryName(registrationCountryCode)}")
                        }
                        DropdownMenu(expanded = countryMenuExpanded, onDismissRequest = { countryMenuExpanded = false }) {
                            registrationCountries.forEach { (code, name) ->
                                DropdownMenuItem(text = { Text(name) }, onClick = { registrationCountryCode = code; countryMenuExpanded = false })
                            }
                        }
                    }
                    Text("Rozměry a hmotnost pro plánování tras", style = MaterialTheme.typography.labelLarge)
                    OutlinedTextField(value = weightTons, onValueChange = { weightTons = it.replace(',', '.') }, label = { Text("Hmotnost vozidla (t)") }, singleLine = true)
                    OutlinedTextField(value = heightMeters, onValueChange = { heightMeters = it.replace(',', '.') }, label = { Text("Výška (m)") }, singleLine = true)
                    OutlinedTextField(value = widthMeters, onValueChange = { widthMeters = it.replace(',', '.') }, label = { Text("Šířka (m)") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !savingVehicle && kind.isNotBlank() && type.isNotBlank() && plate.isNotBlank(),
                    onClick = {
                        val ref = collection ?: return@TextButton
                        val id = editingId ?: java.util.UUID.randomUUID().toString()
                        val existing = vehicles.firstOrNull { it.id == id }
                        val shouldSelect = existing?.selected == true || (editingId == null && vehicles.none { it.selected })
                        val weight = weightTons.toDoubleOrNull() ?: 0.0
                        val height = heightMeters.toDoubleOrNull() ?: 0.0
                        val width = widthMeters.toDoubleOrNull() ?: 0.0
                        val normalizedPlate = plate.trim().uppercase()
                        val data = mapOf(
                            "kind" to kind.trim(),
                            "type" to type.trim(),
                            "plate" to normalizedPlate,
                            "registrationCountryCode" to registrationCountryCode,
                            "weightTons" to weight,
                            "heightMeters" to height,
                            "widthMeters" to width,
                            "selected" to shouldSelect
                        )
                        savingVehicle = true
                        message = "Odesílám vozidlo do Firebase…"
                        ref.document(id).set(data, SetOptions.merge())
                            .addOnSuccessListener {
                                // Úspěch zápisu ověříme samostatným čtením přímo ze serveru.
                                ref.document(id).get(Source.SERVER)
                                    .addOnSuccessListener { saved ->
                                        if (!saved.exists() || saved.getString("plate") != normalizedPlate) {
                                            savingVehicle = false
                                            message = "Firebase zápis nepotvrdil uložené vozidlo. Zkus to znovu."
                                        } else {
                                            vehicles = (vehicles.filterNot { it.id == id } + saved.toDriverVehicle()).sortedBy { it.plate }
                                            serverConfirmed = true
                                            savingVehicle = false
                                            dialogOpen = false
                                            message = "Vozidlo ${normalizedPlate} je uložené a ověřené na serveru Firebase."
                                        }
                                    }
                                    .addOnFailureListener { error ->
                                        savingVehicle = false
                                        message = "Zápis proběhl, ale serverové ověření selhalo: ${error.localizedMessage ?: "chyba"}. Zkontroluj připojení."
                                    }
                            }
                            .addOnFailureListener { error ->
                                savingVehicle = false
                                message = "Vozidlo se nepodařilo uložit do Firebase: ${error.localizedMessage ?: error.message ?: "neznámá chyba"}. Zkontroluj přihlášení a publikovaná pravidla Firestore."
                            }
                    }
                ) { Text(if (savingVehicle) "Ukládám…" else "Uložit") }
            },
            dismissButton = {
                TextButton(enabled = !savingVehicle, onClick = { dialogOpen = false }) { Text("Zrušit") }
            }
        )
    }

    deleting?.let { vehicle ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Smazat vozidlo?") },
            text = { Text("Opravdu chceš smazat vozidlo ${vehicle.plate}?") },
            confirmButton = {
                TextButton(onClick = {
                    collection?.document(vehicle.id)?.delete()
                        ?.addOnSuccessListener {
                            deleting = null
                            if (vehicle.selected) {
                                val next = vehicles.firstOrNull { it.id != vehicle.id }
                                if (next != null) selectVehicle(next) else message = "Vozidlo bylo smazáno."
                            } else message = "Vozidlo bylo smazáno."
                        }
                        ?.addOnFailureListener { error ->
                            deleting = null
                            message = "Vozidlo se nepodařilo smazat: ${error.localizedMessage ?: "chyba"}"
                        }
                }) { Text("Smazat", color = Color(0xFFB3261E)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Zrušit") } }
        )
    }
}
