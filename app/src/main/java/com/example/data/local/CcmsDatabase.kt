package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.local.dao.AuditDao
import com.example.data.local.dao.CallDao
import com.example.data.local.dao.ConfigurationDao
import com.example.data.local.dao.DeviceDao
import com.example.data.local.dao.RecordingDao
import com.example.data.local.dao.SyncQueueDao
import com.example.data.local.dao.TransactionalCallDao
import com.example.data.local.entity.AuditEntity
import com.example.data.local.entity.CallEntity
import com.example.data.local.entity.ConfigurationEntity
import com.example.data.local.entity.DeviceEntity
import com.example.data.local.entity.RecordingEntity
import com.example.data.local.entity.SyncQueueEntity

@Database(
    entities = [
        DeviceEntity::class,
        CallEntity::class,
        RecordingEntity::class,
        SyncQueueEntity::class,
        ConfigurationEntity::class,
        AuditEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class CcmsDatabase : RoomDatabase() {
    abstract fun deviceDao(): DeviceDao
    abstract fun callDao(): CallDao
    abstract fun recordingDao(): RecordingDao
    abstract fun syncQueueDao(): SyncQueueDao
    abstract fun configurationDao(): ConfigurationDao
    abstract fun auditDao(): AuditDao
    abstract fun transactionalCallDao(): TransactionalCallDao

    companion object {
        const val DATABASE_NAME = "ccms_enterprise.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE configurations ADD COLUMN caller_notice_required INTEGER NOT NULL DEFAULT 1",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_recordings_created_at_utc ON recordings(created_at_utc)",
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE calls ADD COLUMN caller_number TEXT")
                db.execSQL("ALTER TABLE calls ADD COLUMN receiver_number TEXT")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE calls ADD COLUMN caller_name TEXT")
                db.execSQL("ALTER TABLE calls ADD COLUMN receiver_name TEXT")
            }
        }

        fun build(context: Context): CcmsDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                CcmsDatabase::class.java,
                DATABASE_NAME,
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
        }
    }
}
