package com.omnitome.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        BookEntity::class,
        BookPartEntity::class,
        ChapterEntity::class,
        ProgressEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class OmnitomeDatabase : RoomDatabase() {
    abstract fun catalogDao(): CatalogDao

    companion object {
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE progress ADD COLUMN partIndex INTEGER")
                db.execSQL("ALTER TABLE progress ADD COLUMN partPositionMs INTEGER")
            }
        }
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN sourceConnectionId TEXT")
                db.execSQL("ALTER TABLE books ADD COLUMN sourceUserId TEXT")
                db.execSQL("ALTER TABLE books ADD COLUMN sourceLibraryId TEXT")
                db.execSQL("ALTER TABLE books ADD COLUMN sourceItemId TEXT")
            }
        }
        fun create(context: Context): OmnitomeDatabase =
            Room.databaseBuilder(context, OmnitomeDatabase::class.java, "omnitome.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()
    }
}
