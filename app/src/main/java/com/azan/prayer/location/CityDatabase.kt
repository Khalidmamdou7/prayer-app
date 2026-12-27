package com.azan.prayer.location

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/** Loads the bundled city list once per process. */
object CityDatabase {
    // Not tied to a screen: recreating the activity (e.g. changing language) must not restart the load.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loading: Deferred<CitySearch>? = null

    suspend fun get(context: Context): CitySearch {
        val app = context.applicationContext
        val load = synchronized(this) {
            loading ?: scope.async {
                app.assets.open("cities.tsv").reader(Charsets.UTF_8).use { CitySearch(CitySearch.parse(it)) }
            }.also { loading = it }
        }
        return load.await()
    }
}
