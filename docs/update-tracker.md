# Source-agnostic update tracker

Use the existing local tracker rather than another scraper or network service.
The release source owns identity, version/build order, channel, platform,
acquisition facets and entitlement. The tracker decides when to poll it and
records what it said; neither the dashboard nor the tracker guesses a URL,
runs its own web scrape, or has a reason to upload a private library to another
server.

## Current pieces

- `GameLinksStore` records explicit per-game links as (provider key, external
  record ID) and the last reported version, URL and check time. Plugin
  availability is separate from the existence of a cached answer. Removing a
  provider must not erase a library link or its cache.
- `SourceUpdateCheck` is the serialized, rate-limited host service. It calls
  each available provider with at most 50 linked IDs, and refreshes the library
  when answers change. An explicit Check now asks all linked providers subject
  to the minute-long per-record cooldown; scheduled background rounds use the
  existing six-hour interval. Reports distinguish answered, unanswered and
  unavailable source records.
- `UpdateSources` and the provider's typed record/download facets are the
  action contract. `RecordCache` stores a provider's returned record and its
  timestamp. A row binds its reported version and exact record; no unrelated
  linked page can substitute, and the record must confirm the release before
  its download choices are shown. Install uses existing explicit actions and
  places new folder-game versions without changing the old version.
- Store-native updates are a different offer type. The store determines
  availability using its own install and build identity, not the linked
  source's display label. They use the existing store installation jobs and
  download policy; discovery itself does not install. The explicit and scheduled
  checks await the native store sweep separately, including unknown game
  results and store library read failures. For Steam, only the installed
  branch's verified depot manifests provide positive update/current evidence.

## Next version of the tracker contract

Move from the single last-reported display version to one durable offer
per source-record, release/build identity, platform and channel. Include the
provider's structured order/comparison or explicit unknown, observed timestamp,
last attempt versus last successful answer, availability, and the acquisition
facet's stable identity. Preserve manual choices for opaque/edition labels
instead of claiming a downgrade or comparing different channels numerically.
Keep acquisition and save-preserving installation separate from observation:
a stored offer is not authorization, and a completed transfer is not a
successful installed version until the library rescan verifies it.

Persist failure/retry/expiry and job outcome by exact offer key; expose local
queries to both gaming shells. If a future shared daemon is necessary for
cross-device sync, mirror only user-authorized normalized release facts and
stable IDs from installed providers, never account credentials, private
download tokens or the underlying site session. Reuse the current source
facet protocol and let each device apply its own install and permission policy.
