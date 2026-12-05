# Do old Liquipedia match pages stay as they are?

Input for the monthly refresh design (docs/ingest.md, "Monthly refresh"). Script: `research/refresh/page_edits.py`, run 2026-11-17 against `lp_9ca9818f5795`. It read the latest revision timestamp of every page in the hidden match category, about 10 listing requests and no content. It then read the last few revisions of 15 seeded random pages.

## Latest edit, counted from the owning event's last series

4,013 match pages belong to events whose last series is at least 120 days old.

| Latest edit | Pages | Share |
|---|---|---|
| Within 7 days | 472 | 11.8% |
| 8 to 30 days | 174 | 4.3% |
| 31 to 90 days | 293 | 7.3% |
| 91 to 365 days | 1,207 | 30.1% |
| Over a year | 1,867 | 46.5% |

So **84% were edited more than 30 days after the event ended**. That's a lower bound, since only the latest edit is visible.

By month of the latest edit, June 2026 stands out with 1,194 pages, a template migration wave. A typical month has 100 to 200 pages from older events.

## What the late edits are (sample of 15)
- **Maintenance, the large majority:** layout template conversions (`convert legacy Box wrappers to TeamCard columns markers`), flag format migrations, a one-character edit run across many pages, link updates, "Participants" section edits.
- **Bot text replacements of team names:** for example `Donstu Esports` to `DONSTU Esports`. Display names change while the team stays the same.
- **Page moves:** an event page renamed to a new title. Match ids built from container ids survive this. Loose matches, keyed by page title, don't.
- **Reverts and small unexplained edits:** a few bytes in result sections, months later.

## What this means for the refresh
- Re-reading only new events would miss changes to old pages. Fetch every changed revision, then let the parsed data decide. Maintenance edits that don't change any series give the same dataset hash.
- Team identity is the team page title, so page moves have to be applied, or one team splits in two.
- A template change across the whole site can break the parser. The change report must stop for a look when many old series change.
