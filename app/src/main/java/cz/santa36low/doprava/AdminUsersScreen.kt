package cz.santa36low.doprava

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctions

private data class CompanyUserRow(
    val uid: String,
    val email: String,
    val displayName: String,
    val role: String,
    val disabled: Boolean
)

@Composable
fun AdminUsersScreen(navy: Color, blue: Color) {
    var users by remember { mutableStateOf<List<CompanyUserRow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("") }
    val functions = remember { FirebaseFunctions.getInstance("europe-west1") }
    val currentUid = FirebaseAuth.getInstance().currentUser?.uid

    fun loadUsers() {
        loading = true
        functions.getHttpsCallable("listCompanyUsers").call()
            .addOnSuccessListener { result ->
                val data = result.data as? Map<*, *>
                val rows = (data?.get("users") as? List<*>)?.mapNotNull { item ->
                    val row = item as? Map<*, *> ?: return@mapNotNull null
                    CompanyUserRow(
                        uid = row["uid"] as? String ?: return@mapNotNull null,
                        email = row["email"] as? String ?: "",
                        displayName = row["displayName"] as? String ?: "",
                        role = row["role"] as? String ?: "driver",
                        disabled = row["disabled"] as? Boolean ?: false
                    )
                }.orEmpty()
                users = rows
                loading = false
                message = ""
            }
            .addOnFailureListener { error ->
                loading = false
                message = error.localizedMessage ?: "Seznam uživatelů se nepodařilo načíst."
            }
    }

    LaunchedEffect(Unit) { loadUsers() }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text("Správa uživatelů", style = MaterialTheme.typography.titleLarge, color = navy)
        Text("Uživatelé se registrují sami svým e-mailem a heslem. Zde jim pouze přiděluješ oprávnění.", color = navy)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { loadUsers() }, enabled = !loading) { Text("Obnovit seznam") }
            if (loading) CircularProgressIndicator()
        }
        if (message.isNotBlank()) Text(message, color = Color(0xFFB3261E))
        if (!loading && users.isEmpty() && message.isBlank()) Text("Zatím nejsou nalezeny žádné účty.", color = navy)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            items(users, key = { it.uid }) { user ->
                var roleMenu by remember(user.uid) { mutableStateOf(false) }
                Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(user.displayName.ifBlank { "Bez jména" }, style = MaterialTheme.typography.titleMedium, color = navy)
                        Text(user.email, color = navy)
                        Text("Role: " + when (user.role) {
                            "admin" -> "Admin"
                            "management" -> "Vedení"
                            else -> "Řidič"
                        }, color = blue)
                        Text(if (user.disabled) "Účet je deaktivovaný" else "Účet je aktivní",
                            color = if (user.disabled) Color(0xFFB3261E) else Color(0xFF287A45))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { roleMenu = true }, enabled = user.uid != currentUid) { Text("Změnit roli") }
                            DropdownMenu(expanded = roleMenu, onDismissRequest = { roleMenu = false }) {
                                listOf("driver" to "Řidič", "management" to "Vedení", "admin" to "Admin").forEach { (role, label) ->
                                    DropdownMenuItem(text = { Text(label) }, onClick = {
                                        roleMenu = false
                                        loading = true
                                        functions.getHttpsCallable("setCompanyUserRole")
                                            .call(mapOf("uid" to user.uid, "role" to role))
                                            .addOnSuccessListener { loadUsers() }
                                            .addOnFailureListener { error ->
                                                loading = false
                                                message = error.localizedMessage ?: "Roli se nepodařilo změnit."
                                            }
                                    })
                                }
                            }
                            Spacer(Modifier.width(4.dp))
                            OutlinedButton(onClick = {
                                loading = true
                                functions.getHttpsCallable("setCompanyUserDisabled")
                                    .call(mapOf("uid" to user.uid, "disabled" to !user.disabled))
                                    .addOnSuccessListener { loadUsers() }
                                    .addOnFailureListener { error ->
                                        loading = false
                                        message = error.localizedMessage ?: "Stav účtu se nepodařilo změnit."
                                    }
                            }, enabled = user.uid != currentUid && !loading) {
                                Text(if (user.disabled) "Aktivovat" else "Deaktivovat")
                            }
                        }
                    }
                }
            }
        }
    }
}
