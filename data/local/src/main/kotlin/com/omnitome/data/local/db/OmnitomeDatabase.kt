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
    version = 2,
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
        fun create(context: Context): OmnitomeDatabase =
            Room.databaseBuilder(context, OmnitomeDatabase::class.java, "omnitome.db")
                .addMigrations(MIGRATION_1_2).build()
    }
}
