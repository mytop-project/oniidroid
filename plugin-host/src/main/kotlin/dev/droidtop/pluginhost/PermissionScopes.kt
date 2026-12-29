package dev.droidtop.pluginhost

import org.json.JSONObject

/** Preserve approval only when scope equality or narrowing can be established from declarations. */
internal object PermissionScopes {
    fun sameOrNarrower(old: DeclaredPermission, new: DeclaredPermission): Boolean =
        old.id == new.id && (old.required || !new.required) &&
            PermissionScopeParameters.sameOrNarrower(old.id, old.extra, new.extra)

    fun sameOrNarrower(old: ExportedApi, new: ExportedApi): Boolean = runCatching {
        // The broker takes the first match. Reordering duplicate declarations is
        // not an equivalent set of actions or permission risks.
        old.ops.map { it.op }.distinct().size == old.ops.size &&
            new.ops.map { it.op }.distinct().size == new.ops.size &&
            old.permissions.map { it.id }.distinct().size == old.permissions.size &&
            new.permissions.map { it.id }.distinct().size == new.permissions.size &&
            old.grantKey == new.grantKey &&
            old.version.substringBefore('.') == new.version.substringBefore('.') &&
            PermissionScopeParameters.same(JSONObject(old.attributes), JSONObject(new.attributes)) &&
            old.ops.toSet().containsAll(new.ops) &&
            old.permissions.map { it.id to it.risk }.toSet().containsAll(new.permissions.map { it.id to it.risk })
    }.getOrDefault(false)
}
