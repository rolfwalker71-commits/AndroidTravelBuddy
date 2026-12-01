package ch.rolfwalker.travelbuddy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.api.userMessage
import ch.rolfwalker.travelbuddy.data.AppModel
import ch.rolfwalker.travelbuddy.ui.components.InlineMessage
import ch.rolfwalker.travelbuddy.ui.components.MessageStyle
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun LoginScreen() {
    val c = TB.colors
    var server by remember { mutableStateOf(AppModel.serverURLText) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val canSubmit = !busy && server.isNotBlank() && username.isNotBlank() && password.isNotEmpty()

    fun submit() {
        if (!canSubmit) return
        scope.launch {
            busy = true; error = null
            try {
                AppModel.login(server, username, password)
                password = ""
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.userMessage } finally { busy = false }
        }
    }

    Box(Modifier.fillMaxSize().background(c.bg).systemBarsPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 36.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(84.dp).clip(RoundedCornerShape(20.dp)).background(c.accent), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.ConfirmationNumber, null, tint = c.onAccent, modifier = Modifier.size(42.dp))
                }
                Text("TravelBuddy", style = TBType.title(34, FontWeight.Bold), color = c.ink)
                Text("Reisen planen, Tickets zur Hand, Kasse im Griff.", style = TBType.text(16), color = c.mute, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(10.dp))
            AppModel.notice?.let { InlineMessage(it, MessageStyle.WARNING) }
            OutlinedTextField(server, { server = it }, label = { Text("Server") }, placeholder = { Text("https://travelbuddy.example.ch") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false))
            OutlinedTextField(username, { username = it }, label = { Text("Benutzername") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Username },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false))
            OutlinedTextField(password, { password = it }, label = { Text("Passwort") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { submit() }),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, if (showPassword) "Passwort verbergen" else "Passwort zeigen")
                    }
                })
            error?.let { InlineMessage(it) }
            Button(onClick = { submit() }, enabled = canSubmit, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                if (busy) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = c.onAccent); Spacer(Modifier.width(8.dp)) }
                Text(if (busy) "Anmelden …" else "Anmelden")
            }
            Text("Dein Passwort wird nicht gespeichert. Nach der Anmeldung merkt sich dieses Gerät nur ein widerrufbares Token.",
                style = TBType.text(12), color = c.mute)
        }
    }
}
