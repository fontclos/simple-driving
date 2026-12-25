package com.simpledriving.app.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

object TripLegState {
    const val READY_OUTBOUND = "READY_OUTBOUND"
    const val DRIVING_OUTBOUND = "DRIVING_OUTBOUND"
    const val READY_FOR_RETURN = "READY_FOR_RETURN"
    const val DRIVING_RETURN = "DRIVING_RETURN"
    const val COMPLETED = "COMPLETED"
}

/**
 * Persists the currently active round-trip (A->B and paired B->A) so hours after parking,
 * opening the phone app or Android Auto immediately surfaces "Start Return Trip".
 */
@Entity(tableName = "active_trip")
data class ActiveTripEntity(
    @PrimaryKey val id: Int = 1,
    val originLabel: String,
    val originLat: Double,
    val originLon: Double,
    val destLabel: String,
    val destLat: Double,
    val destLon: Double,
    val activePairId: String,
    val legState: String = TripLegState.READY_OUTBOUND,
    val responseJson: String,
    val offlineRegionId: Long? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Saved places (HOME, WORK, FAVORITE, RECENT) stored strictly on-device (privacy-first GDPR).
 */
@Entity(tableName = "saved_places")
data class SavedPlaceEntity(
    @PrimaryKey val id: String,
    val kind: String, // HOME | WORK | FAVORITE | RECENT
    val label: String,
    val shortLabel: String,
    val lat: Double,
    val lon: Double,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

@Dao
interface ActiveTripDao {
    @Query("SELECT * FROM active_trip WHERE id = 1 LIMIT 1")
    fun observeActiveTrip(): Flow<ActiveTripEntity?>

    @Query("SELECT * FROM active_trip WHERE id = 1 LIMIT 1")
    suspend fun getActiveTrip(): ActiveTripEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertActiveTrip(trip: ActiveTripEntity)

    @Query("UPDATE active_trip SET legState = :legState, updatedAtMs = :updatedAtMs WHERE id = 1")
    suspend fun updateLegState(legState: String, updatedAtMs: Long = System.currentTimeMillis())

    @Query("UPDATE active_trip SET offlineRegionId = :regionId, updatedAtMs = :updatedAtMs WHERE id = 1")
    suspend fun updateOfflineRegionId(regionId: Long?, updatedAtMs: Long = System.currentTimeMillis())

    @Query("DELETE FROM active_trip")
    suspend fun clearActiveTrip()
}

@Dao
interface SavedPlaceDao {
    @Query("SELECT * FROM saved_places ORDER BY updatedAtMs DESC LIMIT 20")
    fun observeAll(): Flow<List<SavedPlaceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(place: SavedPlaceEntity)

    @Query("DELETE FROM saved_places WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Database(
    entities = [ActiveTripEntity::class, SavedPlaceEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun activeTripDao(): ActiveTripDao
    abstract fun savedPlaceDao(): SavedPlaceDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "simple_driving.db",
                ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
            }
        }
    }
}
