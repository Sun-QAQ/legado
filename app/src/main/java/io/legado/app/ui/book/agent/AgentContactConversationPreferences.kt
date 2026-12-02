package io.legado.app.ui.book.agent

import android.content.Context
import android.content.SharedPreferences
import io.legado.app.constant.PreferKey
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal object AgentContactConversationPreferences {
    private const val PREFIX = "${PreferKey.aiContactConversationId}."

    fun currentId(context: Context, contact: AgentContactKey): String? =
        context.getPrefString(PREFIX + contact.tag)

    fun remember(context: Context, contact: AgentContactKey, id: String?) =
        context.putPrefString(PREFIX + contact.tag, id.orEmpty())

    fun observe(context: Context) = callbackFlow {
        val preferences = context.defaultSharedPreferences
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key.startsWith(PREFIX)) trySend(Unit)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }.map {
        context.defaultSharedPreferences.all.entries.mapNotNull { (key, value) ->
            if (key.startsWith(PREFIX) && value is String) key.removePrefix(PREFIX) to value else null
        }.toMap()
    }.distinctUntilChanged()
}
