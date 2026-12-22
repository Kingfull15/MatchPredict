# Design backup: navy 60-30-10 theme

A copy of `client-android/src/main/res` as it was on 2026-12-14, before the glass design
(navy `#000080` background, lighter-blue boxes, amber accent, 16dp rounded corners, custom
dropdown). Java code was not needed for this restore: the dropdown code already works with both.

## Restore

```sh
scripts/restore-design.sh navy-60-30-10
```

or by hand: delete `client-android/src/main/res` and copy `design-backups/navy-60-30-10/res`
back to that place, then rebuild.
