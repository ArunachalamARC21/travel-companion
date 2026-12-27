package com.travelassistant.ui

import com.travelassistant.BuildConfig
import com.travelassistant.companion.GeminiSpeech
import androidx.compose.runtime.staticCompositionLocalOf
import com.travelassistant.companion.CompanionPage
import com.travelassistant.companion.CompanionStore
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.travelassistant.R
import com.travelassistant.core.Account
import com.travelassistant.core.Appearance
import com.travelassistant.core.Contact
import com.travelassistant.core.PlanFrom
import com.travelassistant.core.Profile
import com.travelassistant.core.ProfileStore
import com.travelassistant.core.RideSettings
import com.travelassistant.core.garage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal typealias TownFinder = suspend (String) -> List<PlanFrom.Town>

/** Goes to Profile, from a screen that is missing something kept there. */
val LocalOpenProfile = staticCompositionLocalOf<() -> Unit> { {} }

/** A quiet way to fill in what is missing. Not an error. */
@Composable
internal fun AddInProfile(text: String = "Add in Profile") {
    val open = LocalOpenProfile.current
    Text(
        text,
        Modifier.clickable(onClick = open).padding(vertical = 6.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

internal val LocalCompanion = staticCompositionLocalOf<Pair<CompanionStore, GeminiSpeech>?> { null }

private enum class Page(val title: String) {
    VEHICLES("Vehicles"), PREFERENCES("Preferences"), SPOTS("Usual spots"), CONTACTS("Emergency contacts"),
    SPOTIFY("Spotify"), COMPANION("Companion"), GEMINI("Gemini key"), APPEARANCE("Appearance"),
    DATA("Your data")
}

@Composable
internal fun ProfileScreen(
    store: ProfileStore,
    preferences: PreferencesViewModel,
    ride: RideSettings,
    onRide: RideChange,
    songs: SongsViewModel,
    towns: TownFinder,
) {
    val profile by store.profile.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    SpotifyPageOpener(songs)

    val shown = page
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (shown == null) {
            PageTitle("Profile")
            OutlinedTextField(
                value = profile.name,
                onValueChange = { name -> store.update { it.copy(name = name) } },
                label = { Text("Your name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            val spots = preferences.form.usualSpots.split(',').count { it.isNotBlank() }
            val subtitles = mapOf(
                Page.VEHICLES to ride.garage().joinToString(", ") { it.name },
                Page.PREFERENCES to "Home town, people, likes",
                Page.SPOTS to "$spots saved",
                Page.CONTACTS to "${profile.contacts.size} contacts, ${profile.mechanics.size} mechanics",
                Page.SPOTIFY to if (songs.account == Account.SIGNED_IN) "Connected" else "Not connected",
                Page.COMPANION to "Saved conversations",
                Page.GEMINI to when {
                    profile.geminiKey.isNotBlank() -> "Your own key"
                    BuildConfig.GEMINI_API_KEY.isNotBlank() -> "Built-in key"
                    else -> "Not added"
                },
                Page.APPEARANCE to profile.appearance.label,
                Page.DATA to "Export and import",
            )
            Page.entries.forEach { entry ->
                ListItem(
                    headlineContent = { Text(entry.title) },
                    supportingContent = { Text(subtitles.getValue(entry)) },
                    trailingContent = { Icon(painterResource(R.drawable.ic_chevron), null) },
                    modifier = Modifier.clickable { page = entry },
                )
                HorizontalDivider()
            }
            return@Column
        }
        BackHandler { page = null }
        TextButton(onClick = { page = null }) { Text("← Profile") }
        Text(shown.title, style = MaterialTheme.typography.headlineSmall)
        when (shown) {
            Page.VEHICLES -> VehicleList(ride, onRide)
            Page.PREFERENCES -> {
                HomeTown(preferences, towns)
                PeopleStepper(ride.people) { people -> onRide { it.copy(people = people) } }
                PreferenceField(preferences, "Likes", preferences.form.likes) { preferences.form.copy(likes = it) }
                PreferenceField(preferences, "Avoid", preferences.form.avoid) { preferences.form.copy(avoid = it) }
                PreferenceField(preferences, "Listening", preferences.form.listening) {
                    preferences.form.copy(listening = it)
                }
                SavePreferences(preferences)
            }
            Page.SPOTS -> {
                PreferenceField(preferences, "Usual spots", preferences.form.usualSpots) {
                    preferences.form.copy(usualSpots = it)
                }
                SavePreferences(preferences)
            }
            Page.CONTACTS -> {
                Text("Kept on this phone and shown under Need help, even with no signal. 112 is always there.")
                Contacts("Emergency contacts", profile.contacts) { list -> store.update { it.copy(contacts = list) } }
                Contacts("Mechanics", profile.mechanics) { list -> store.update { it.copy(mechanics = list) } }
            }
            Page.SPOTIFY -> SpotifyAccount(songs)
            Page.COMPANION -> LocalCompanion.current!!.let { (store, speech) -> CompanionPage(store, speech) }
            Page.GEMINI -> GeminiKey(profile, store)
            Page.DATA -> DataPage()
            Page.APPEARANCE -> Appearance.entries.forEach { choice ->
                Row(
                    Modifier.fillMaxWidth().clickable { store.update { it.copy(appearance = choice) } },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(profile.appearance == choice, onClick = null, Modifier.padding(12.dp))
                    Text(choice.label)
                }
            }
        }
    }
}

/** Opens the pages Spotify asks for, such as its sign-in. */
@Composable
internal fun SpotifyPageOpener(songs: SongsViewModel) {
    val context = LocalContext.current
    LaunchedEffect(songs.openUrl) {
        songs.openUrl?.let {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it))) }
            songs.opened()
        }
    }
}

@Composable
internal fun SpotifyAccount(songs: SongsViewModel) {
    if (BuildConfig.SPOTIFY_CLIENT_ID.isBlank()) {
        Text("Songs need your own Spotify setup. This build has none; see the project page on GitHub.")
        return
    }
    when (songs.account) {
        Account.SIGNED_OUT -> Button(onClick = songs::signIn) { Text("Connect Spotify") }
        Account.SIGN_IN_AGAIN -> {
            Text("The app now needs different Spotify permissions.")
            Button(onClick = songs::signIn) { Text("Sign in again") }
            TextButton(onClick = songs::signOut) { Text("Disconnect") }
        }
        Account.SIGNED_IN -> {
            Text("Connected" + songs.userName?.let { " as $it" }.orEmpty())
            TextButton(onClick = songs::signIn) { Text("Sign in again") }
            TextButton(onClick = songs::signOut) { Text("Disconnect") }
        }
    }
    songs.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Text(
        "Playing inside the app needs the Spotify app on this phone, a Premium account, and an account the " +
            "app's owner has added (the owner and up to 5 others). Without these, songs open in Spotify.",
        style = MaterialTheme.typography.bodySmall,
    )
}

/** The home town, used when your location can't be read. */
@Composable
internal fun HomeTown(preferences: PreferencesViewModel, towns: TownFinder) {
    var query by rememberSaveable { mutableStateOf("") }
    var found by remember { mutableStateOf<List<PlanFrom.Town>>(emptyList()) }
    var note by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Text("Home town: ${preferences.form.homeBase}")
    OutlinedTextField(
        query, { query = it },
        label = { Text("Change home town") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    TextButton(
        enabled = query.isNotBlank(),
        onClick = {
            scope.launch {
                note = null
                try {
                    found = towns(query.trim())
                    if (found.isEmpty()) note = "Nothing in India by that name."
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    note = "Search didn't work. Check your connection."
                }
            }
        },
    ) { Text("Search") }
    note?.let { Text(it) }
    found.forEach { town ->
        ListItem(
            headlineContent = { Text(town.name) },
            supportingContent = { Text(town.detail) },
            modifier = Modifier.clickable {
                preferences.setHome(town.name, town.point)
                found = emptyList()
                query = ""
            },
        )
    }
    if (found.isNotEmpty()) OsmCredit()
}

@Composable
internal fun PreferenceField(
    preferences: PreferencesViewModel,
    label: String,
    value: String,
    change: (String) -> PreferencesForm,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { preferences.edit(change(it)) },
        label = { Text(label) },
        supportingText = { Text("Separate with commas") },
        enabled = preferences.loaded,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SavePreferences(preferences: PreferencesViewModel) {
    Button(
        onClick = preferences::save,
        enabled = preferences.loaded && !preferences.saving,
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Save") }
    preferences.message?.let { Text(it) }
}

@Composable
private fun Contacts(title: String, list: List<Contact>, onChange: (List<Contact>) -> Unit) {
    var name by rememberSaveable(title) { mutableStateOf("") }
    var phone by rememberSaveable(title + "phone") { mutableStateOf("") }
    Text(title, style = MaterialTheme.typography.titleMedium)
    list.forEach { contact ->
        ListItem(
            headlineContent = { Text(contact.name) },
            supportingContent = { Text(contact.phone) },
            trailingContent = { TextButton(onClick = { onChange(list - contact) }) { Text("Remove") } },
        )
    }
    OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(
        phone, { phone = it }, label = { Text("Phone number") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth(),
    )
    TextButton(
        enabled = name.isNotBlank() && phone.any(Char::isDigit),
        onClick = {
            onChange(list + Contact(name.trim(), phone.trim()))
            name = ""
            phone = ""
        },
    ) { Text("Add") }
}

@Composable
private fun GeminiKey(profile: Profile, store: ProfileStore) {
    var key by remember { mutableStateOf("") }
    Text(
        when {
            profile.geminiKey.isNotBlank() -> "Your own key is in use. It stays on this phone."
            BuildConfig.GEMINI_API_KEY.isNotBlank() -> "The key built into the app is in use."
            else -> "No key yet. Get a free one at aistudio.google.com/apikey and paste it below."
        },
    )
    OutlinedTextField(
        key, { key = it }, label = { Text("Your Gemini API key") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
    )
    TextButton(
        enabled = key.isNotBlank(),
        onClick = {
            store.update { it.copy(geminiKey = key.trim()) }
            key = ""
        },
    ) { Text("Use this key") }
    if (profile.geminiKey.isNotBlank()) {
        TextButton(onClick = { store.update { it.copy(geminiKey = "") } }) { Text("Remove my key") }
    }
}
