package com.wifish.app.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface HotspotProfileDao {
    @Query("SELECT * FROM hotspot_profiles ORDER BY isActive DESC, updatedAtMs DESC")
    fun observeAll(): Flow<List<HotspotProfileEntity>>

    @Query("SELECT * FROM hotspot_profiles WHERE isActive = 1 LIMIT 1")
    fun observeActive(): Flow<HotspotProfileEntity?>

    @Query("SELECT * FROM hotspot_profiles WHERE isActive = 1 LIMIT 1")
    suspend fun getActive(): HotspotProfileEntity?

    @Query("SELECT COUNT(*) FROM hotspot_profiles")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(profile: HotspotProfileEntity): Long

    @Update
    suspend fun update(profile: HotspotProfileEntity)

    @Query("UPDATE hotspot_profiles SET isActive = 0")
    suspend fun clearActiveFlags()

    @Query("UPDATE hotspot_profiles SET isActive = 1 WHERE id = :profileId")
    suspend fun setActive(profileId: Long)

    @Query("DELETE FROM hotspot_profiles WHERE id = :profileId")
    suspend fun deleteById(profileId: Long)
}

@Dao
interface ClientDao {
    @Query("SELECT * FROM clients ORDER BY isOnline DESC, lastSeenMs DESC")
    fun observeAll(): Flow<List<ClientEntity>>

    @Query("SELECT COUNT(*) FROM clients WHERE isOnline = 1")
    fun observeOnlineCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM clients WHERE isManuallyBlocked = 1 OR authStatus = 'BLOCKED'")
    fun observeBlockedCount(): Flow<Int>

    @Query("SELECT * FROM clients WHERE macAddress = :macAddress LIMIT 1")
    suspend fun getByMac(macAddress: String): ClientEntity?

    @Query("SELECT * FROM clients WHERE ipAddress = :ipAddress AND ipAddress != '' LIMIT 1")
    suspend fun getByIp(ipAddress: String): ClientEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(client: ClientEntity): Long

    @Update
    suspend fun update(client: ClientEntity)

    @Query("UPDATE clients SET isOnline = 0, authStatus = CASE WHEN isManuallyBlocked = 1 THEN 'BLOCKED' ELSE 'DISCONNECTED' END WHERE isOnline = 1")
    suspend fun markAllOffline()

    @Query("UPDATE clients SET isOnline = 0 WHERE macAddress = :macAddress")
    suspend fun markOffline(macAddress: String)

    @Query("UPDATE clients SET isOnline = :isOnline, lastSeenMs = :timestampMs WHERE macAddress = :macAddress")
    suspend fun setOnline(macAddress: String, isOnline: Boolean, timestampMs: Long)

    @Query("UPDATE clients SET portalAuthorized = 1, authStatus = 'AUTHORIZED', isOnline = 1, lastSeenMs = :timestampMs WHERE macAddress = :macAddress")
    suspend fun authorizeByMac(macAddress: String, timestampMs: Long)

    @Query("UPDATE clients SET portalAuthorized = 0, authStatus = 'PORTAL_PENDING', lastSeenMs = :timestampMs WHERE macAddress = :macAddress")
    suspend fun revokeAuthorizationByMac(macAddress: String, timestampMs: Long)

    @Query("UPDATE clients SET isManuallyBlocked = :blocked, authStatus = CASE WHEN :blocked = 1 THEN 'BLOCKED' ELSE 'DISCONNECTED' END WHERE macAddress = :macAddress")
    suspend fun setBlocked(macAddress: String, blocked: Boolean)

    @Query("UPDATE clients SET customLabel = :label, notes = :notes WHERE macAddress = :macAddress")
    suspend fun updateLabelAndNotes(macAddress: String, label: String, notes: String)

    @Query("DELETE FROM clients WHERE id = :clientId")
    suspend fun deleteById(clientId: Long)

    @Query("DELETE FROM clients")
    suspend fun clearAll()
}

@Dao
interface ConnectionAttemptDao {
    @Query("SELECT * FROM connection_attempts ORDER BY timestampMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 500): Flow<List<ConnectionAttemptEntity>>

    @Query("SELECT COUNT(*) FROM connection_attempts")
    fun observeTotalCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM connection_attempts WHERE macAddress = :macAddress OR (ipAddress = :ipAddress AND :ipAddress != '')")
    suspend fun countForClient(macAddress: String, ipAddress: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(attempt: ConnectionAttemptEntity): Long

    @Query("DELETE FROM connection_attempts")
    suspend fun clearAll()
}

@Dao
interface WrongPasswordDao {
    @Query("SELECT * FROM wrong_passwords ORDER BY timestampMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 500): Flow<List<WrongPasswordEntity>>

    @Query("SELECT COUNT(*) FROM wrong_passwords")
    fun observeTotalCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM wrong_passwords WHERE (macAddress = :macAddress AND :macAddress != '') OR (ipAddress = :ipAddress AND :ipAddress != '')")
    suspend fun countForOffender(macAddress: String, ipAddress: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: WrongPasswordEntity): Long

    @Query("DELETE FROM wrong_passwords WHERE id = :recordId")
    suspend fun deleteById(recordId: Long)

    @Query("DELETE FROM wrong_passwords")
    suspend fun clearAll()
}

@Dao
interface MacFilterRuleDao {
    @Query("SELECT * FROM mac_filter_rules ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<MacFilterRuleEntity>>

    @Query("SELECT * FROM mac_filter_rules WHERE ruleType = :ruleType ORDER BY createdAtMs DESC")
    suspend fun getByType(ruleType: String): List<MacFilterRuleEntity>

    @Query("SELECT * FROM mac_filter_rules WHERE macAddress = :macAddress LIMIT 1")
    suspend fun getByMac(macAddress: String): MacFilterRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(rule: MacFilterRuleEntity): Long

    @Delete
    suspend fun delete(rule: MacFilterRuleEntity)

    @Query("DELETE FROM mac_filter_rules WHERE id = :ruleId")
    suspend fun deleteById(ruleId: Long)
}

@Dao
interface HotspotEventDao {
    @Query("SELECT * FROM hotspot_events ORDER BY timestampMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 500): Flow<List<HotspotEventEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(event: HotspotEventEntity): Long

    @Query("DELETE FROM hotspot_events")
    suspend fun clearAll()
}
