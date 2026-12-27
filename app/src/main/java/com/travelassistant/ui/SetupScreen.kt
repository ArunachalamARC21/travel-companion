package com.travelassistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.travelassistant.core.ProfileStore
import com.travelassistant.core.RideSettings

/** Shown once, on a first launch. Everything here can be skipped and changed later in Profile. */
@Composable
internal fun SetupScreen(
    store: ProfileStore,
    preferences: PreferencesViewModel,
    ride: RideSettings,
    onRide: RideChange,
    songs: SongsViewModel,
    towns: TownFinder,
) {
    val profile by store.profile.collectAsStateWithLifecycle()
    fun done() = store.update { it.copy(setupDone = true) }
    SpotifyPageOpener(songs)
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Set up", style = MaterialTheme.typography.headlineMedium)
            Text("All of this is optional and stays on this phone.")
            OutlinedTextField(
                profile.name, { name -> store.update { it.copy(name = name) } },
                label = { Text("Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            HomeTown(preferences, towns)
            Text("Your vehicles", style = MaterialTheme.typography.titleMedium)
            VehicleList(ride, onRide)
            PeopleStepper(ride.people) { people -> onRide { it.copy(people = people) } }
            PreferenceField(preferences, "Likes", preferences.form.likes) { preferences.form.copy(likes = it) }
            PreferenceField(preferences, "Avoid", preferences.form.avoid) { preferences.form.copy(avoid = it) }
            Text("Spotify", style = MaterialTheme.typography.titleMedium)
            SpotifyAccount(songs)
            Button(
                onClick = {
                    preferences.save()
                    done()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Done") }
            TextButton(onClick = ::done, modifier = Modifier.fillMaxWidth()) { Text("Skip") }
        }
    }
}
