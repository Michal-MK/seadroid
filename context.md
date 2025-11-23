Goal:
Enable folder synchronization on Android

1. Analyze the file download and upload procedure. Backup is already implemented in the project.
2. Add debug buttons to trigger folder sync. (pull push)
3. Add user interface options for folder selection into prefs_settings_2.xml and the corresponding viewmodel.


Sync Direction: Do you want:

Option A: Two-way sync (pull changes from server + push local changes) - Yes but not in this prototype
Option B: Separate pull and push operations that can be triggered independently - Yes now
Option C: Just add pull (download) functionality to complement existing push - Yes now
Conflict Resolution: When the same file exists locally and on server with different versions, should we:

Always prefer server version? - allow choice
Always prefer local version? - ignore
Compare timestamps and use newer? - allow choice
Notify user for manual resolution? - no
Debug Buttons Location: Where should the debug pull/push buttons appear: pick a sutiable location.

In the settings fragment (prefs_settings_2.xml)?
As a separate debug activity? - no
In the folder backup section itself? - create a new section
Folder Selection UI: For the sync folders, do you want:

Same folder selection as current backup (reuse existing)? - yes if possible
Separate folder selection for sync vs backup? - yes
Ability to map different local folders to different server folders? - not now