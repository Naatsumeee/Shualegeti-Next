package top.naatsumeee.shua.next.plugin

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import top.naatsumeee.shua.next.contract.SlotAction
import top.naatsumeee.shua.next.contract.UiSlotRegistry
import top.naatsumeee.shua.next.contract.plugin.PluginManifest
import top.naatsumeee.shua.next.data.db.PluginDao

class DefaultUiSlotRegistry(
    private val pluginDao: PluginDao
) : UiSlotRegistry {
    private val json = Json { ignoreUnknownKeys = true }

    override fun observeActions(slot: String): Flow<List<SlotAction>> =
        pluginDao.observeAll().map { plugins ->
            plugins.filter { it.enabled }.flatMap { entity ->
                val manifest = runCatching {
                    json.decodeFromString(PluginManifest.serializer(), entity.manifestJson)
                }.getOrNull() ?: return@flatMap emptyList()
                manifest.extensionPoints
                    .filter { it.slot == slot }
                    .map { ep ->
                        SlotAction(
                            pluginId = entity.pluginId,
                            slot = ep.slot,
                            title = ep.title,
                            subtitle = ep.subtitle,
                            iconPath = ep.icon,
                            route = ep.route
                        )
                    }
            }
        }
}
