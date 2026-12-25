package com.nasrii0133.anla.history

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

/**
 * ANLA kalıcı yerel belge geçmişi için Room veritabanı.
 *
 * Üretim ortamında yıkıcı migration (fallbackToDestructiveMigration) kullanılmaz;
 * gelecekteki şema değişiklikleri açık Migration tanımları ile yönetilecektir.
 */
@Database(
    entities = [DocumentHistoryEntity::class],
    version = 1,
    exportSchema = true
)
@TypeConverters(HistoryTypeConverters::class)
abstract class AnlaDatabase : RoomDatabase() {

    abstract fun documentHistoryDao(): DocumentHistoryDao

    companion object {
        const val DATABASE_NAME: String = "anla_document_history.db"

        @Volatile
        private var instance: AnlaDatabase? = null

        fun getInstance(context: Context): AnlaDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AnlaDatabase::class.java,
                    DATABASE_NAME
                )
                    .build()
                    .also { instance = it }
            }
        }

        fun createInMemoryForTesting(context: Context): AnlaDatabase {
            return Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                AnlaDatabase::class.java
            )
                .allowMainThreadQueries()
                .build()
        }
    }
}
