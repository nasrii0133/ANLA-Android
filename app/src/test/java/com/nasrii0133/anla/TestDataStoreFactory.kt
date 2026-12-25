package com.nasrii0133.anla

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import kotlinx.coroutines.CoroutineScope
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File

/**
 * Windows JVM ortamında AndroidX DataStore 1.1.1 FileStorage'ın `File.renameTo()` kısıtını
 * tetiklemeden gerçek disk kalıcılığını test etmek için resmi OkioStorage tabanlı DataStore oluşturur.
 */
internal fun createTestPreferencesDataStore(
    file: File,
    scope: CoroutineScope
): DataStore<Preferences> {
    return DataStoreFactory.create(
        storage = OkioStorage(
            fileSystem = FileSystem.SYSTEM,
            serializer = PreferencesSerializer,
            producePath = { file.toOkioPath() }
        ),
        scope = scope
    )
}
