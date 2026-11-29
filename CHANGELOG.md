# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/).
<!--
and this project *will* adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html) with its 1.0.0 release.
-->

## [0.31] - 2026-11-28

### Added

- Information tab: tournament specific webhook publication parameters (`webhook.url` and `webhook.secret` become the default)
- Information tab: add a select for the ratings reference ladder (FFG / EGF)
- Pairing tab: games live broadcast URL, shown in standings

### Changed

- The refresh report title gives the date of each rating list used
- French tournaments show and take ratings on the FFG ladder scale everywhere
- Team tournaments: the individual standings have a Team column
- Team tournaments: the team standings show the score of each match, `5+(4)`, instead of the first board's colour
- Team tournaments: printing the Teams tab lists teams by level, each with its players in board order, rank and rating
- Team tournaments publish their standings only
- WordPress plugin: with `view="pairings"` or `view="standings"` to publish only standings or pairings
- WordPress plugin: the `/tournaments/` pages work on a fresh install or update, with no permalinks save

### Fixed

- Refresh ratings uses French ladder first
- Team tournaments: in the individual standings, tied players are ordered by rating
- Printed and published pairing tables have translated headers

## [0.30] - 2026-11-27

### Added

- Teams: added **Minimum number players** and **Team level** parameters (Teams tab)

### Changed

- The documentation pages can be read without logging in

## [0.29] - 2026-11-12

### Added

- Placement criteria BDW4, BDW3, BDW2 and BDW1 for teams (first nth board wins)

### Changed

- Teams: add players firstname initial in default team name

### Fixed

- OpenGotha import/export: fixed "both loose", bye players, teams and pairgo/rengo team tournaments (teams named after players)
- Teams: pairing an odd number of teams was failing

## [0.28] - 2026-11-10

### Fixed

- Fixes OpenGotha import (handle parameters missing in OG, McMahon without handical imported as Swiss, komi wrong)
- Windows installer: bump to Java 21, fix install path and config properties location

## [0.27] - 2026-11-07

### Added

- Corpus tests: replay real opengotha tournament files round by round
- French system pairing (Swiss with a sliding Mac Mahon-like bonus: r−1 starting-level groups at round 1, one fewer each round, plain Swiss for the last two rounds) — every player may still win, strong players meet early, games stay close in level.
- Webhook: the external site's `/health` answer may list its capabilities (`players`, `presences`, `pairings`, `standings`)
- WordPress plugin to publish pairings, results and standings on a club site
- Allow distinct placement criteria for the pairings and the standings
- Board wins criterion, first tie-breaker by default for team tournaments
- Printing, publishing or entering results make a round public: ask confirmation for subsequent destructive actions
- Print result sheets for a custom tables selection
- Direct-Confrontation, Simple Direct-Confrontation and EGF Direct-Confrontation (as defined by EGF rules) placement criteria
- Add a 'playing all rounds' filter to the Mc Mahon groups dialog
- Add a per-week display filter for events lasting more than one week
- Standings tab: country/club and inactive players display options
- Bulk players import & re-import
- External authentication: per-operator externally managed ACL of an instance's tournaments (typically for EGC)
- Multi-operator live synchronisation (Server-Sent Events over HTTP/2, polling over HTTP/1.1)
- History view of a tournament, allowing to undo up to a specific past user action
- Perfect pairings browsing: uncommitted pairings (without any result) can be browsed using Next & Prev buttons
- Per instance tournaments file caching, to avoid re-parsing tournament files at each call (stored files are checked for freshness)

### Fixed

- "Find another optimal pairing" was silently unavailable in any round with a bye
- Fix jigo scoring, SOS-n and cumulative score
- SOSW family criteria were broken
- Team tournaments now stable
- Removed Explain feature and button for now: it could loose results and pairings
- Fix behavior of rank and rating for ratings refresh, bulk uploads and honorary ratings
- Fix same-club avoidance rule: blank/placeholder clubs (xxxx, NoCb) never match
- results were not displayed correctly with blackFirst option set to true
- Add EU iso for Europe, as EGD does
- Fix UK/GB iso country bug
- Late participants registration: participation defaults to false for already paired rounds
- Default shared secret was broken in standalone mode
- Teams tab is now printable, team names editable
- Advanced parameters edition should not reload the information tab

### Removed

- Standings freeze: final standings are always computed from the current results.

## [0.26] - 2026-06-22

### Added

- Team tournaments: a board's colours can be overridden from the result screen (swap), without changing the match result.

### Fixed

- Team tournaments: fixed team tournament results behavior
- Team tournaments: editing a paired team match no longer wipes the entered board results ; a table move keeps them, swapping the two teams' colours cascades to every board, and only a genuinely new matchup rebuilds the boards.
- Team tournaments: deleting a player who belongs to a team is now refused — it used to leave a dangling member and make the whole tournament unloadable.
- Manual game edit: the white player was validated against the black id (copy-paste), letting an invalid white through.
- A failed view→api call now logs the method, URL and `api.external.url` source, instead of a bare connection error.
- Team tournaments: toggling a team's participation on the pairing page now drops/restores all of its players for that round (a team has no skip of its own).
- EGF export: even-game tournaments (swiss, or McMahon at zero correction) now get the `.h9` extension instead of `.h0`.
- Changing the standalone port (`webapp.port`) no longer requires updating `webapp.external.url`/`api.external.url` by hand: they are derived from the connector when not explicitly set.
- A malformed or stale API bearer now gets a 401 instead of a 500.

## [0.25] - 2026-05-28

### Added

- French tournaments: unlicenced player licences are displayed in red.
- Option to drop players who didn't play any game (on by default).

### Changed

- Rating/rank: when unlinked, the rank becomes an honorary grade — pairing always uses the rating-derived rank.
- EGD ratings are now fetched through a proxy to bypass Cloudflare bot protection; Refresh Ratings feature polished.
- Preliminary players shown in italic.
- Pretty-print tournament JSON export.
- Reviewed terminal colors / no-colors handling.
- Synchronized config-properties documentation between code, `doc/` and `pairgoth.properties.example`.

### Fixed

- Negative ratings are now allowed as input.
- Chain button display problem on older Firefox versions.
- Toggling final/preliminary in player edit now enables Save.
- Suppressed a spurious invalid-round error.

## [0.24] - 2026-05-22

### Added

- Webhook feature: allows to connect Pairgoth to a tournament or EGC website.
- Chained rating/rank toggle in the player dialog (link/unlink rating and rank).
- Pro ranks handling.
- Ratings: button to refresh ratings of registered players from EGD/FFG; freeze-by-date for the rating snapshot used by a tournament; configurable ratings source URLs.
- Online documentation with markdown rendering from the `doc/` folder. Reference ready (yet too much of a technical doc), Tutorial still in preparation.
- Adjusted-time preview shown live below the time-settings row (and added as a comment line in `.h9` exports).
- Geographic parameters: explicit "main-club adjustment" toggle (off by default) with a configurable detection threshold and a live "detected main club" readout in the parameters dialog.
- `session.timeout.minutes` property override for the HTTP session idle timeout (WAR default raised to 240 min).
- `display.pairing.blackFirst` property to set the Black-vs-White display order at the deployment level (replaces the per-user cookie).
- Sync-from-website now updates already-registered players (last-wins on rank, rating, club, country, name, round participation, external ids) and returns a structured report (added / updated / unchanged / blocked / failed).
- French tournaments: reminder in the publish dialog to send the EGF and FFG result files to `echelle@jeudego.org` (with a pre-addressed mailto link).

### Changed

- Case of players names is now aligned with the expected EGF / FFG formats and encodings.
- Results page: winner / loser colors switched from OpenGotha's darkred/blue to muted green / dimmed gray.

### Fixed

- `avoid same family` and `main club adjustments` parameters were not persisted.
- Club-code casing regression in `.tou`/`.h` exports re-introduced in 0.22 (legacy `toCapitals` was lowercasing FFG club codes like `75Al`).

## [0.23] - 2025-11-30

### Added

- `avoidSameFamily` geographic criterion (avoid pairing players from the same club with the same family name).
- Per-user preference for "Black vs White" display order

### Fixed

- Results display for PAIRGO and RENGO tournaments.

## [0.22] - 2025-11-29

### Added

- MacMahon 3.9 file import support.
- EGD PIN appended to `.h9` export rows.
- Local-club nuanced geographic criteria: when a club gathers > 40% of the field, same-club avoidance is relaxed between locals (full / half / no bonus depending on local-vs-stranger configuration).

### Fixed

- Null `teamName` in team-tournament registration view.

## [0.21] - 2025-11-29

### Added

- Team-of-individuals tournament support (teams composition page, display of individual standings below team standings, constraints on team updates).
- Beta of the *explain* page (per-pair pairing-weight breakdown, heat map).
- `PairingListener` class to collect or print weights once (avoids double-computation in tests).
- API / configuration / model documentation refresh.

### Changed

- Upgrade Kotlin to 2.1.21.
- Use nicer HTTP headers when querying ratings.
- Normalize country code to UK instead of GB on incoming data.

### Fixed

- EGF/FFG export name case: Title_Case instead of UPPERCASE (per Sylvain's August 2024 report — corrected again in 0.24).
- `.tou` and `.h` export format issues (inner `name=`, country code casing, version coherence).
- Treat zero byoyomi / zero increment as Sudden death in the time-system comment.
- Stale Lucene reader after ratings index rebuild.
- Race condition in player search-index synchronization.
- Ratings fetch: don't request brotli compression.

## [0.20] - 2025-05-16

### Added

- Add a threshold in main club proportion after which geographic criteria are not applied

### Changed

- Reduce default value of the white/black balance weight from 1e6 to 1e3

## [0.19] - 2025-01-20

Maintenance release. Some tests still need some fixing.

### Added

- Added *this* changelog

### Changed

- Same behaviour than latest opengotha for detRandom: symmetric for pairings, asymmetric for colors
- Refactor pairing tests for better readability

### Fixed

- Correction of ByePlayer choice in Swiss system
- MM floor and bar were resetted to default values when editing advanced parameters
- Review DUDD

## [0.18] - 2024-12-02

Maintenance release.

### Fixed

- Choosing *ScoreX* placement parameter in a Swiss tournament would break the interface

## [0.17] - 2024-09-09

Maintenance release

### Changed

- Use 'Japanese byo-yomi' rather than 'Standard byo-yomi' everywhere

### Fixed

- Default displayed round feature was broken
- SOS and friends were displayed as 0 in some cases
- Default date format was broken in the en-US locale

## [0.16] - 2024-09-05

This is a major release which integrates all the additions and fixes coded during the EGC 2024.

### Added

- Review Korean translation, thanks to Oh Chimin
- Add config options to enable/disable and show/hide egf & ffg ratings (defaults depend on tournament country)
- Choose a round to display by default (first incomplete one, or last for the standings)
- Add an option to *freeze* the standings for the last round. Once frozen, names, clubs, levels and even pairings can be changed, but the scores and the standings will stay the same.
- Double-click on result set it back to unknown
- Show previous games on focused pairable on the pairings tab
- Add ScoreX standings parameter
- Display a mouse-over popup tooltip with the opponent name in the standings
- Allow sorting in the standings
- Tables numbers exclusion mechanism
- Manual tables handing ; keep track of manually changed tables numbers, kept when renumbering games
- Ask confirmation if a table number manual change would trigger a renumbering

### Changed

- Align on opengotha for SOS and SOSOS missed rounds calculations
- Review randomness parameter interface (-> none/deterministic/non-deterministic)
- Review rounding option: correct choice is 'round down' or 'no rounding'
- Smaller font in lists, but only on screen
- Review registration page and display MMS of preliminary players
- Implement a specfic version of popup mouse-over tooltips for handled devices
- Show handicap in results tab
- Show MMS in registration page
- Store backups in an 'history' subdirectory

- [Tests] Display expected and actual pairings when pairing tests fail
- [Tests] Symmetric deterministic randomness

### Fixed

- Fix scores calculation in Swiss tournaments
- Correctly import OpenGotha BYE players
- Export all BYE players in OpenGotha format
- 'BIP' should always be black, BYE player white.
- Fix CUSSW calculation for 'round 0'
- Sanitize character set in ISO exports
- Escape XML entities in OpenGotha exports
- Fix missing result sheets bug
- Fix filtered stripped tables
- Fix handicap calculation
- Bugfix in tournament deletion
- Fix controls display bug in tournament creation on mm/swiss changes

## [0.15] 2024-07-22

### Added

- Add a Korean translation, thanks to Ariane Ougier

### Changes

- Do not count preliminary players in round stats
- MM/Swiss can only be chosen at tournament creation (and display according fields properly)
- Translate `d` and `k`

### Fixes

- Fix handling of BIP game in tables renumbering

## [0.14] 2024-06-19

### Added

- Integrate German translation, thanks to Roland Illig
- Add a Clear Results button on the results tab

### Fixes

- Fix several issues when printing
- Fix a potential NPE in recomputeDUDD

## [0.13] 2024-05-30

### Changes

- Use middle of groups for DUDD by default
- Remove encoding choice at export, choose encoding automatically
- Use MMS to choose ByePlayer if Mac-Mahon tournament
- Use mmBase for the starting Mac-Mahon score in secondary criteria
- Lots of refactoring in tests
- Update secondary criteria to match OpenGotha v3.52
- Backport DUDD calculation from 3.52
- Do not apply secondary criteria when MMS>bar and NBwin>round/2
- Make A-Z browsing a toggle button
- Review results highlighting
- Ladder browsing mode improvement

### Fixes

- Never take current round into account for scoring bonus of unplayed rounds
- Fix scores calculation problem: all pairables must be known, even if not playing previous rounds
- Recompute DUDD at import
- Parameter barThresholdActive was not taken into account

## [0.12] 2024-05-10

### Fixes

- Fix language header parsing
- Disable spellcheck on text input fields
- Take handicap into account in SOS, SOSOS, SODOS
- Fix firstSeed and secondSeed display problem in advanced parameters
- Fix mmsFloor update problem
- Protection against non-parsable Accept-Language header

## [0.11] 2024-05-06

### Changes

- Review up/down arrow behavior and scroll into view in search result list

### Fixes

- Fix registration button state in players form

## [0.10] 2024-04-19

### Added

- Tournament short name autofill
- Teams tournaments handling
- Let registration status tune participation column opacity
- Handle clicks on participation disks
- Search by EGF PIN prefix
- Add a tournament overview dialog
- Add a Windows installer

### Changes

- Review automatic rating/rank calculations
- Print komi on result sheets
- Only colorize logs on unix/linux platforms
- Little more compact and cleaner form inputs

### Fixes

- Better handling of underscores in player index
- Fix countries order in dropdown controls
- EGF format uses handicap correction for file extension
- Bugfix: at H-2, 1h should become 0
- Importing json should tolerate a BOM
- Do not put BOM when exporting json file

## [0.9] 2024-04-10

### Changes

- Review search scroll behavior
- Ask for confirmation before dropping changes or unregistering a player
- Display FFG licence or PIN

### Fixes

- Fix printing under chrome and firefox
- Don't check empty pins in duplicates check
- Fix import/export of egf pin and ffg licence
- Click on final/preliminary was resetting skipped rounds
- Fix OpenGotha import of standard byoyomi
- Review FFG ratings import

## [0.8] 2024-03-30

### Added

- Pairgoth Json export

### Changes

- Fall back to last fetched ratings file on i/o error while updating
- Defaults players country codes to uppercase

### Fixes

- Review EGF ratings import

## [0.7] 2024-03-25

### Fixes

- Fix OpenGotha import

## [0.6] 2024-03-15

### Added

- CSV Export

## [0.5.1] 2024-03-15

### Added

- Add rating date tootip, and avoid registering twice a player
- Add config property for ratings date freeze

### Fixes

- Fix tournament creation regression

## [0.5] 2024-03-14

### Added

- Option to use baseMMS+round/2 for SOS
- Add roundDownScore option to options dialog
- Add tournament director field
- Display more infos in MM groups popup
- Delete button for tournaments
- Let user specify encoding for export

### Changes

- Review printing
- Review maxTime: by convention to 0 if none
- Use player base score for non-played rounds SOS
- Review MMS rounding
- One tournament files directory per user for oauth

### Fixes

- Fix SOSOS calculation
- Fix end date display
- Fix skipped rounds in OpenGotha import
- Fix results page sorting and filtering
- Fix pairgoth import and EGF/FFG export missing flush
- Fix translation of top menu
- Review filtering on registration status
- Fix .tou format publication
- Fix sorting on Reg column
- Fix UK/GB problem
- Fix date display format

## [0.4] 2024-02-29

### Added

- Add HTML format export
- Add a 'final' filter to registration page
- A-Z browsing in registration dialog

### Changes

- More compact display for table cells by default
- Review API authentication
- Review players search behavior (arrow keys and click outside)

## [0.3] 2024-02-21

### Added

- Email/pass logins using sqlite db
- Show license status for French players in EGF ladder
- Allow sorting on participation column
- Implement rounding option
- OAuth authentication
- Visual feedback for registration
- Tables reordering (and use pseudo-ranks for table level)
- Results filtering feature
- Registration dialog: rank gives rating if not updated manually before
- Pairing tab: display stats at top, and persist scroll

### Changes

- Handle additionnal seeding criterium
- B&W printing for participation color disks
- Sort by descending rating and not rank in groups edition popup
- Pairing tab: print pairables instead of games when no game yet

### Fixes

- Fix country import in ratings
- Review responsive layout
- Fix printing
- Fix sticky headers
- Fix tables number OpenGotha export
- Positive corrections need a '+' sign for clarity
- Fix bug in missed rounds computation
- Fix FFG license handling

## [0.2] 2024-01-28

### Added

- Advanced parameters dialog
- Edit pairable round status in pairing window
- Mac Mahon groups edition
- Result sheets printing
- Persistence of search toggle buttons in registration dialog
- Persistence of scroll position on refresh
- Persistence of tables sorting on refresh
- Registration status handling
- Game edition dialog
- Select all in lists for pair/unpair
- Allow results changes in previous rounds
- Handling of half MMS point for missed rounds
- Always choose white for the strongest player with handicap
- Implement 'sesame' authentication

### Changes

- Remove parameters we do not support
- Centralized versionning, and web server ressources cache fooling
- For FFG, display licence state in search window
- Add individual correctionMms field
- Persistent dialog state and recap for registration
- Don't list non final pairables in standings
- Handicap based on MMS
- Review page layout and margins
- Remove games against ByePlayer when computing SOSOS and SODOS
- Remove games against ByePlayer when computing color balance
- Recomputing dudd when adding games
- Allow unpairing of games without result in previous rounds
- Remove special handing for location of online tournaments

### Fixes

- Fix opengotha export header
- Fix MMS computation for current round and while pairing
- Accept utf BOM prefix in imported xml file
- Fix threshold edition
- Fix results count update
- Fix result sheets printing with BYE
- Fix mmsCorrection import/export
- Fix pseudo rank
- Fix BIP unpairing

## [0.1] 2023-12-26

Initial release.


