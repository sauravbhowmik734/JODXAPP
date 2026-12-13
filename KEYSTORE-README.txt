JODX SIGNING - NEVER CHANGE (for any person or AI editing this project)

keystore : keystore/jodx.keystore
alias    : jodx
password : set in your own local.properties (keystore.storePassword / keystore.keyPassword)
           — see local.properties.example. Never hardcode it in build.gradle.kts
           or commit it anywhere in this repository.
package  : com.jodx.videomusic.app  (applicationId)

Do not replace, regenerate or delete the production keystore, and do not edit
signingConfigs or applicationId. Any change stops updates from installing over
the old app for existing users.

Keep a private backup of keystore/jodx.keystore somewhere safe (NOT in this
repo, NOT in any public location). It, along with its password, is the only
thing that lets you ship an update that Android will install over the existing
app for current users. If it is ever lost or leaked, you cannot recover it —
you would have to ship a new app under a new applicationId and existing users
would need to reinstall.

Each update: only increase versionCode and versionName.
