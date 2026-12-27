package com.travelassistant.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Preferences
import com.travelassistant.core.PreferencesRepository
import com.travelassistant.core.Vehicle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** The single preferences row. Place results are never stored. */
@Entity(tableName = "preferences")
internal data class PreferencesEntity(
    @PrimaryKey val id: Int,
    val vehicle: String,
    val likes: String,
    val avoid: String,
    val homeBase: String,
    val homeLat: Double,
    val homeLng: Double,
    val usualSpots: String,
    val listening: String,
)

@Dao
internal interface PreferencesDao {
    @Query("SELECT * FROM preferences WHERE id = 0")
    fun observe(): Flow<PreferencesEntity?>

    @Upsert
    suspend fun upsert(row: PreferencesEntity)
}

@Database(entities = [PreferencesEntity::class], version = 1, exportSchema = false)
internal abstract class PreferencesDatabase : RoomDatabase() {
    abstract fun dao(): PreferencesDao
}

private val stringList = ListSerializer(String.serializer())

private fun encode(list: List<String>): String = Json.encodeToString(stringList, list)

private fun decode(text: String, fallback: List<String>): List<String> =
    try {
        Json.decodeFromString(stringList, text)
    } catch (e: IllegalArgumentException) {
        fallback
    }

internal fun Preferences.toEntity() = PreferencesEntity(
    id = 0,
    vehicle = vehicle.name,
    likes = encode(likes),
    avoid = encode(avoid),
    homeBase = homeBase,
    homeLat = homeLocation.lat,
    homeLng = homeLocation.lng,
    usualSpots = encode(usualSpots),
    listening = encode(listening),
)

internal fun PreferencesEntity.toPreferences() = Preferences(
    vehicle = Vehicle.entries.firstOrNull { it.name == vehicle } ?: Preferences.DEFAULT.vehicle,
    likes = decode(likes, Preferences.DEFAULT.likes),
    avoid = decode(avoid, Preferences.DEFAULT.avoid),
    homeBase = homeBase,
    homeLocation = GeoPoint(homeLat, homeLng),
    usualSpots = decode(usualSpots, Preferences.DEFAULT.usualSpots),
    listening = decode(listening, Preferences.DEFAULT.listening),
)

internal class RoomPreferencesRepository(private val dao: PreferencesDao) : PreferencesRepository {
    override val preferences: Flow<Preferences> =
        dao.observe().map { it?.toPreferences() ?: Preferences.DEFAULT }

    override suspend fun save(p: Preferences) = dao.upsert(p.toEntity())
}

private var database: PreferencesDatabase? = null
private val databaseLock = Any()

fun createPreferencesRepository(context: Context): PreferencesRepository {
    val db = synchronized(databaseLock) {
        database ?: Room.databaseBuilder(
            context.applicationContext,
            PreferencesDatabase::class.java,
            "preferences.db",
        ).build().also { database = it }
    }
    return RoomPreferencesRepository(db.dao())
}
