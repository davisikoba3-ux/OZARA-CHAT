package com.ozara.plus.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        AccountEntity::class,
        ChatThreadEntity::class,
        ChatMessageEntity::class,
        StatusEntity::class,
        CallLogEntity::class,
        StickerEntity::class,
        BrowserDownloadEntity::class,
        OzaraDirectoryEntity::class
    ],
    version = 7,
    exportSchema = false
)
abstract class OzaraDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun chatDao(): ChatDao
    abstract fun statusDao(): StatusDao
    abstract fun callDao(): CallDao
    abstract fun stickerDao(): StickerDao
    abstract fun browserDownloadDao(): BrowserDownloadDao
    abstract fun directoryDao(): OzaraDirectoryDao

    companion object {
        @Volatile
        private var INSTANCE: OzaraDatabase? = null

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE accounts ADD COLUMN ozaraNumber TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE accounts ADD COLUMN ozaraNumberFormatted TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE accounts ADD COLUMN ozaraCountryCode TEXT NOT NULL DEFAULT '+256'")
                db.execSQL("ALTER TABLE accounts ADD COLUMN country TEXT NOT NULL DEFAULT 'Uganda'")
                db.execSQL("ALTER TABLE accounts ADD COLUMN countryCode TEXT NOT NULL DEFAULT 'UG'")
                db.execSQL("ALTER TABLE accounts ADD COLUMN language TEXT NOT NULL DEFAULT 'en'")
                db.execSQL("ALTER TABLE accounts ADD COLUMN numberFindPrivacy TEXT NOT NULL DEFAULT 'EVERYONE'")
                db.execSQL("ALTER TABLE accounts ADD COLUMN showNumberInGroups INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE accounts ADD COLUMN isProfileComplete INTEGER NOT NULL DEFAULT 1")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_accounts_ozaraNumber ON accounts(ozaraNumber)")

                db.execSQL("ALTER TABLE chat_threads ADD COLUMN peerOzaraNumber TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE chat_threads ADD COLUMN isBlocked INTEGER NOT NULL DEFAULT 0")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS ozara_directory (
                        uid TEXT NOT NULL PRIMARY KEY,
                        displayName TEXT NOT NULL,
                        username TEXT NOT NULL,
                        avatarUrl TEXT NOT NULL DEFAULT '',
                        bio TEXT NOT NULL DEFAULT 'Hey, I''m on OZARA+',
                        ozaraNumber TEXT NOT NULL,
                        ozaraNumberFormatted TEXT NOT NULL,
                        ozaraCountryCode TEXT NOT NULL DEFAULT '+256',
                        country TEXT NOT NULL DEFAULT 'Uganda',
                        countryCode TEXT NOT NULL DEFAULT 'UG',
                        numberFindPrivacy TEXT NOT NULL DEFAULT 'EVERYONE',
                        isBlocked INTEGER NOT NULL DEFAULT 0,
                        isOnline INTEGER NOT NULL DEFAULT 1,
                        lastSeenText TEXT NOT NULL DEFAULT 'Online'
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_ozara_directory_ozaraNumber ON ozara_directory(ozaraNumber)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ozara_directory_username ON ozara_directory(username)")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_threads ADD COLUMN isVerified INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE chat_threads ADD COLUMN isSuspended INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE chat_threads ADD COLUMN suspendedReason TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE ozara_directory ADD COLUMN isVerified INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE statuses ADD COLUMN isVerified INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE accounts ADD COLUMN isSuspended INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE accounts ADD COLUMN suspendedReason TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE accounts ADD COLUMN installedAppVersion TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE ozara_directory ADD COLUMN isSuspended INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE statuses ADD COLUMN songTitle TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE statuses ADD COLUMN songArtist TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE statuses ADD COLUMN songPreviewUrl TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE statuses ADD COLUMN songArtworkUrl TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE statuses ADD COLUMN songTrackId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE statuses ADD COLUMN songStartMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE statuses ADD COLUMN musicVolume INTEGER NOT NULL DEFAULT 80")
                db.execSQL("ALTER TABLE statuses ADD COLUMN videoVolume INTEGER NOT NULL DEFAULT 100")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS index_ozara_directory_ozaraNumber")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ozara_directory_ozaraNumber ON ozara_directory(ozaraNumber)")
            }
        }

        fun getInstance(context: Context): OzaraDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    OzaraDatabase::class.java,
                    "ozara_v5_offline.db"
                )
                    .addMigrations(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
