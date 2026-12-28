# Install identity and directory names

The install directory is a location, not the game's title or identity. A managed import can eventually use a directory named by an install ID and display the full title from library metadata. Existing installs stay in their existing folders.

## Existing authority

- `games.uid` is the existing logical game identity. `game_claims` records store IDs, hashes, accepted aliases and other evidence. `game_locators` maps a device and exact existing entry locator to that identity.
- `LibraryGameGroup` supplies a title, segments, versions and independent copies. Each copy retains its actual library entry, physical path (if known), installed state, language, platform, modifications and source.
- Existing launch, save, download, and sync paths still use their established locators. Do not replace them with a display title, a guessed game UID, or a new directory token.

The read-only `LibraryInstallPreview` joins these existing records. It never mints an identity or edits claims. A group with differing or absent registered UIDs has no single proven UID; duplicate entry IDs or identical physical paths are reported rather than folded together. The preview does not resolve symlinks, claim that a path exists, or grant authority to read or write it.

## A managed new import

`InstallIdentityPlan.planNew` takes an independently minted UUIDv4, an already-selected storage root ID, and explicit game/segment/version/variant/source metadata. The proposed relative directory is `install-<uuid>`, independent of title and aliases. It refuses any observed sibling name (including a case-only alias) or already reserved UUID. It never creates or reuses a directory.

The proposal is not a durable reservation or install manifest yet. A future transaction must:

1. Revalidate the selected root, its mount identity and write authorization. Atomically reserve a new directory without following links or accepting a preexisting empty directory.
2. Store the install UUID, exact committed locator, root identity, logical identity/claims, segment, version and variant in the existing library authority. The import must reserve the UUID and directory together; no parallel catalog or title-based identity.
3. Stage the content, verify the existing installer/scanner contract and commit the locator only on success. The existing launch/save path remains literal and points to the committed installation, not an inferred folder based on title.
4. Support restart/reconciliation without silently selecting some other directory; failed installs never remove preexisting user files.

For adopted installations, the locator stays exactly where it is. No existing directory is renamed, moved, rehashed or parsed again solely to introduce this scheme. A later explicit adoption transaction may persist an independent install UUID for that existing locator; it must preserve launch history, saves and links, and detect locator conflicts first. A display-name change never initiates a filesystem move.

## Acceptance

Synthetic tests exercise multipart versions and variants, differing logical identities behind the same display name, missing identities, duplicate locators, case-insensitive name collisions, and a display/title change without changing the proposed directory. The identity preview test verifies that no games, claims or locators are inserted or modified. Integration into actual imports and their durable storage is deliberately not enabled by the read-only model.
