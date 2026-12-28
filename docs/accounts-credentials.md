# Accounts and credentials (first slice)

Settings > Accounts & Credentials is the one place for every sign-in and key droidtop holds.

## What is listed

- **Game stores** (Steam, Epic, GOG and the rest): built-in accounts, not plugins. Read from `PcStore` / `StoreLibrary`
  (`signedIn`, `accountName`, `signOut`, the store's own sign-in screen or key row).
- **Plugin sites**: one row per approved plugin that declares a `web.session` site, from `PluginStore.installed` and
  `PluginWebAccount`. Stores a plugin provides (`PluginStoreLibrary`) share that one account and are not listed again.
- Existing credential rows, moved from Network: download sites, file hosts, debrid accounts, network shares and cloud
  storage (ids unchanged), beside the GitHub account, scraper keys and Keys. Network keeps the debrid options, the
  browser and a link here.

`AccountsCredentialsProjection` projects the first two into the shared `LoginRecord` shape
(`dev.droidtop.lib.plugins.ui`). It is a view over host state: nothing is stored, no record holds a secret.

## Identity

- Built-in owner: `LoginOwner.BuiltIn(storeKey)`.
- Plugin owner: `LoginOwner.Plugin(pluginId, generation)`, generation = `archiveDigest:approvedKeySha256` (lower case)
  of the installed record. An updated or re-approved plugin is a new owner.
- A plugin's own claims (status, links, the account name it reports) are not shown as facts. Its label is shown, with
  control and direction characters removed and at most 40 characters.
- The built-in embedded vendor pages offer scoped host WebView Autofill; Steam has app approval and native password Autofill, Legacy Games native password Autofill. Existing browser/device-code sign-ins can use the actual provider's browser passkey if supported. This first slice has no native third-party relying party or claim of support for one.

## Permission rules

- The page never grants `web.session`. Signing in needs it already GRANTED, read again at the moment of the action
  (`PluginWebAccount.grantedNow`, `open(..., strict = true)`, checked before the view opens and before the session is saved).
- With ASK or DENIED the page says sign-in is off and links to Permissions (the central screen when it is registered,
  else the plugin's page). It changes nothing.
- Signing out of a kept session is available to the owner for the exact installed account even if its current permission is off. A session epoch invalidates late native sign-in, broker and renewal results after clear. A completed dialog cannot restore a forgotten credential.
- The older store pages and a plugin's page lead to this same detail page; they keep no account state.

## Shared Login facet

The shared versioned wire declaration and typed projection live in mytop-plugins (exact consumer pin). A declared `accounts.credentials` facet is parsed strictly, resolved through the same signed installed owner and actual host-owned `site` adapter, and can neither name an OAuth endpoint nor supply actions, account status or secrets. The host bridges existing admitted manifest web.session accounts so older plugins keep their one management entry. It asks new declarations only on the actual Accounts screen, through the existing verified plugin runner with userInitiated=false and existing grants. Settings search does not execute plugins. Neither admission nor a facet request creates permissions.
