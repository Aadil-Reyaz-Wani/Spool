package com.aadil.spool.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aadil.spool.core.model.currentTimeMillis
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
@Entity(tableName = "filaments", indices = [Index(value = ["uuid"], unique = true), Index(value = ["owner_id"])])
data class Filament(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val brand: String,
    val material: String,
    @ColumnInfo(name = "color_name")
    val colorName: String,
    @ColumnInfo(name = "color_hex")
    val colorHex: Long,
    @ColumnInfo(name = "total_weight", defaultValue = "0")
    val totalWeight: Double = 0.0,
    @ColumnInfo(name = "current_weight", defaultValue = "0")
    val currentWeight: Double = 0.0,
    @ColumnInfo(name = "temp_nozzle", defaultValue = "0")
    val tempNozzle: Int = 0,
    @ColumnInfo(name = "temp_bed", defaultValue = "0")
    val tempBed: Int = 0,
    @ColumnInfo(name = "note", defaultValue = "")
    val note: String,
    @ColumnInfo(name = "price", defaultValue = "0")
    val price: Double = 0.0,
    @ColumnInfo(name = "timestamp", defaultValue = "0")
    val timestamp: Long = currentTimeMillis(),
    @ColumnInfo(name = "dry_baseline_weight")
    val dryBaselineWeight: Double? = null,
    @ColumnInfo(name = "dry_baseline_tare_grams")
    val dryBaselineTareGrams: Double? = null,
    @ColumnInfo(name = "last_weighed_tare_grams")
    val lastWeighedTareGrams: Double? = null,
    @ColumnInfo(name = "last_dried_at")
    val lastDriedAt: Long? = null,
    val uuid: String = Uuid.random().toString(),
    @ColumnInfo(name = "owner_id", defaultValue = "''")
    val ownerId: String = "",
    // NULL means the original currency was never recorded. Never infer it from Settings.
    @ColumnInfo(name = "currency_code")
    val currencyCode: String? = null,
    @ColumnInfo(name = "archived_at")
    val archivedAt: Long? = null,
    @ColumnInfo(name = "weight_verification")
    val weightVerification: String? = null,
    // NULL retains ambiguous legacy zeroes. False means no price was entered.
    @ColumnInfo(name = "price_known")
    val priceKnown: Boolean? = null,
)
