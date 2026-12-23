# Design backup: navy 60-30-10 theme

A copy of `client-android/src/main/res` as it was on 2026-12-14, before the glass design
(navy `#000080` background, lighter-blue boxes, amber accent, 16dp rounded corners, custom
dropdown).

## Restore

```sh
scripts/restore-design.sh navy-60-30-10
```

or by hand: delete `client-android/src/main/res` and copy `design-backups/navy-60-30-10/res`
back to that place.

**Then one fix is needed before the app builds.** The backup is older than the *Server address
(testing)* field that `LoginActivity` uses. Copy these from the replaced design (the script saves it
in `design-backups/before-restore-<time>/`):

- `res/layout/activity_login.xml`: the whole `TextInputLayout` with id `server_layout`
- `res/values/strings.xml`: the `server_address` string

Then rebuild. This restore has not been tried since the field was added.
