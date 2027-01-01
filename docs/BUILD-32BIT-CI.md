# Build CI 32 bits — `armeabi-v7a` + `x86`

Workflow : [`.github/workflows/build-32bit-apks.yml`](../.github/workflows/build-32bit-apks.yml)

Ce workflow produit les **deux APK 32 bits distinctes** de cette version
(`versionCode 23`, `versionName 0.1.0-beta.18`, Android 8.0/API 26 minimum) :

| APK | ABI native unique | Matériel cible |
|---|---|---|
| `NEMESIS-v0.1.0-beta.18-32bit-armeabi-v7a.apk` | `armeabi-v7a` | Téléphones ARM32 (ARMv7-A) |
| `NEMESIS-v0.1.0-beta.18-32bit-x86.apk` | `x86` | Intel 32 bits : Chromebooks et émulateurs Intel en processus 32 bits |

Chaque APK est construite avec `-PnemesisAbis=<abi> :app:assembleRelease` :
elle ne contient que les bibliothèques natives de son ABI (Chaquopy/Python
et PRoot `libproot`/`libproot-loader`/`libtalloc`/`libandroid-shmem` de la
même ABI). L'application choisit ensuite le rootfs correspondant à l'ABI
réelle du processus (`armeabi-v7a` → Alpine `armhf`, Debian `arm` ;
`x86` → Alpine `x86`, Debian `i686`).

## Lancer le build

Actions du dépôt → **Build 32-bit APKs (armeabi-v7a + x86)** → *Run workflow* :

- `run_emulator_tests=true` : en plus des builds, joue les tests
  instrumentés sur un émulateur API 29 `x86_64` démarré manuellement
  (voir ci-dessous).

**Ce workflow de build ne crée aucune release** : les APK sont livrées
en **artefacts du run** (page du run Actions → section *Artifacts* →
`nemesis-32bit-<abi>`), avec `SHA256SUMS.txt` dans chaque artefact.
La publication en release est un acte manuel séparé, à la demande du
propriétaire : le workflow `publish-1.0.0-release.yml` (déclenché par
création du tag) transfère les artefacts d'un run validé vers la
release sans reconstruire. Releases publiées : `v1.0.0` (run
`52251951527`) et `v1.0.1` (run `52375241776`), le 2026-12-28 ;
`v1.0.2` (run `52548309001`, le 2026-12-29) — étiquette de release
1.0.2 sur décision du propriétaire, APK internes 1.0.3/code 33
conservés tels que compilés (aucun rebuild), précision écrite dans
les notes de la release. `v1.0.3` (run `53126265020`, le
2026-12-29) — APK internes 1.0.3/code 34 (le code 34 remplace le
code 33 publié sous l'étiquette v1.0.2), mêmes clé et signature.
`v1.0.4` (run `53144694551`, le 2026-12-29) — versionName
1.0.4/code 35, mêmes clé et signature.
`v1.0.5` (run `53149250035`) — versionName
1.0.5/code 36, mêmes clé et signature.

Un `push` sur `main` relance les builds (artefacts du run), sans émulateur.
Un `push` sur une branche de session `arena/*` lance en plus l'émulateur :
`workflow_dispatch` n'est disponible que pour un workflow déjà sur la
branche par défaut, donc tant que cette branche de session n'est pas
mergée dans `main`, le `push` est le chemin de déclenchement complet.

## Ce qui est vérifié automatiquement

1. **Hôte (`verify-host`)** — `scripts/ci/verify_rootfs.py` retélécharge les
   quatre archives que l'application télécharge sur l'appareil (Alpine
   `x86`/`armhf`, Debian `i686`/`arm`), vérifie leur SHA-256 épinglé dans
   `proot_runtime.SPECS`, le marqueur de distribution et la machine ELF du
   shell/busybox, puis contrôle que **tous** les paquets de
   `proot_runtime.PACKAGES` existent dans les index officiels Alpine v3.22
   (`x86`, `armhf`) et Debian trixie (`binary-i386`, `binary-armhf`).
   Les tests Python `test_arm32_runtime` et `test_linux_volume` tournent aussi.
2. **Builds** — chaque APK est inspectée par `scripts/ci/verify_apk.py` :
   ABI native unique, chaque `.so` en ELF 32 bits de la bonne machine
   (ARM=40, x86=3), présence PRoot + Chaquopy, `versionCode`/`versionName`,
   `native-code` unique via `aapt2`, signature `apksigner` (empreinte du
   certificat publiée dans le résumé de vérification).
3. **Émulateur `x86` (`emulator-x86`)** — émulateur API 29 `google_apis` x86_64 démarré manuellement (KVM, log de boot capturé) ; l'APK `x86` release et son APK
   d'instrumentation release (même signature) sont installées sur un
   émulateur Android 8.1/API 27, puis
   `ProotDistro32BitInstrumentedTest` installe **Alpine puis Debian par le
   code de l'application** (`environment_install` → téléchargement du rootfs,
   extraction, paquets signés, compte `nemesis`/`sudo`, vérification), les
   sélectionne et exécute de vraies commandes (`python3`, `node`, `git`,
   `dpkg`…). `ProotDistroInstrumentedTest` rejoue ensuite Debian déjà installé.

## Limite : pas d'émulateur ARM32 dans GitHub Actions

Les runners GitHub sont des hôtes x86_64 : l'APK `armeabi-v7a` y est
vérifiée statiquement (ELF, bibliothèques, rootfs `armhf`, dépôts) mais
**n'est pas exécutée sur Android ARM32 en CI**. Son installation Alpine /
Debian doit être confirmée sur le téléphone ARM32 concerné :

1. Installer l'APK `armeabi-v7a` (voir la remarque signature ci-dessous).
2. *Paramètres → Environnements d'exécution* : installer **Alpine**, lancer
   un terminal (`cat /etc/alpine-release` → `3.22.8`, `python3 --version`,
   `node --version`), puis installer **Debian** (`cat /etc/os-release` →
   trixie, `dpkg --version`).
3. En cas d'échec, joindre le **Journal d'installation** conservé sur
   l'appareil (même écran), sans données privées.

## Signature des APK CI

Le workflow signe avec **un seul secret** du dépôt s'il est présent :
`NEMESIS_SIGNING_BUNDLE_B64` — base64 d'un JSON contenant
`keystore_b64`, `store_password`, `key_password`, `alias` et
`store_type` (PKCS12 pour les clés openssl, JKS pour keytool). C'est la
forme créée par `scripts/ci/create-signing-key.sh`. L'ancienne forme à
4 secrets (`NEMESIS_KEYSTORE_BASE64`, `NEMESIS_KEYSTORE_PASSWORD`,
`NEMESIS_KEY_PASSWORD`, `NEMESIS_KEY_ALIAS`, défaut `upload`) reste
acceptée en repli mais n'est plus nécessaire.

Sans ces secrets, il génère une clé CI **éphémère** pour le run : les APK
s'installent sur un appareil vierge et les deux APK d'un même run
partagent la même clé, mais elles ne peuvent pas être installées
par-dessus un build signé avec une autre clé — notamment pas par-dessus
l'officielle beta.17.1 (certificat historique
`ac7c5151…e9347`, conservé hors dépôt). Pour obtenir des builds CI
installables les uns par-dessus les autres, définir les secrets ci-dessus
avec un keystore dédié aux builds de test, par exemple :

```bash
keytool -genkeypair -keystore nemesis-ci.jks -alias upload -keyalg RSA \
  -keysize 2048 -validity 10000 -storepass "$STORE_PASSWORD" \
  -keypass "$KEY_PASSWORD" -dname "CN=NEMESIS CI,O=NEMESIS,C=FR"
base64 -w0 nemesis-ci.jks   # -> secret NEMESIS_KEYSTORE_BASE64
```

Ne jamais committer un keystore ni ses mots de passe dans Git.

### Clé persistante (à créer une seule fois par le propriétaire)

Le dépôt contient un assistant de création unique :

```bash
bash scripts/ci/create-signing-key.sh
```

À lancer depuis une machine de confiance ou un Codespace authentifié avec
`gh` : il génère un keystore hors dépôt, enregistre les quatre secrets
Actions ci-dessus et affiche le mot de passe uniquement dans le terminal
local pour sauvegarde immédiate. Le keystore et le mot de passe doivent
être sauvegardés hors Git (gestionnaire de mots de passe / support hors
ligne) : sans eux, les futurs APK ne pourront plus s'installer par-dessus
ceux signés avec cette clé.

À la date du 2026-12-27, l'environnement CI/sandbox ne dispose pas de la
permission d'écriture sur les secrets du dépôt (HTTP 403 sur l'API Actions
secrets) : la création effective reste donc une action manuelle du
propriétaire via le script ci-dessus. Tant que les secrets ne sont pas
présents, le workflow retombe sur une clé éphémère propre à chaque run.
Le premier build signé avec la clé persistante ne pourra pas s'installer
par-dessus un build éphémère précédent : une désinstallation de l'ancien
APK de test sera nécessaire (sans supprimer `/sdcard/Nemesis`).

## Validation 1.0.0 (run 52200584772, commit ff4c16f) — 3 ABI, signature persistante

Fusion de `main` `c7ddbae` (version 1.0.0 + Firebase ; `proot_runtime`
inchangé par main, le runtime beta.22 validé est conservé tel quel),
versionCode 30. Pipeline complète restaurée : `verify-host` (rootfs
x86/armhf/aarch64 + indices officiels des 3 ABI), builds **armeabi-v7a +
x86 + arm64-v8a** (pureté ABI/ELF/signature par `verify_apk.py` étendu :
arm64 = classe 2, machine 183), puis `emulator-x86`.

**CI entièrement verte** : host checks OK ; 3 builds OK ; émulateur x86
**Alpine OK (47.467 s)** et **Debian OK (660.389 s)**, `proof=` présents
dans les commentaires de commit. Artefacts : `nemesis-32bit-armeabi-v7a`
id 18012028113, `nemesis-32bit-x86` id 18012362209,
`nemesis-32bit-arm64-v8a` id 18012685668. Aucune release créée.

**Signature persistante confirmée** : aucune annotation « EPHEMERAL »
sur les 3 jobs build du run → le secret unique
`NEMESIS_SIGNING_BUNDLE_B64` est détecté, décodé et utilisé partout
(même clé pour les 3 APK et les runs suivants ; le bundle de secours
est dans `nemesis-signing-backup/`, ignoré par Git). Premier build
signé durablement : pour passer d'un build éphémère (beta.23/24) à la
1.0.0, désinstaller l'ancien APK de test (signature différente) sans
toucher `/sdcard/Nemesis` ; ensuite les mises à jour s'installent
par-dessus.

Correctifs trouvés pendant cette validation : `::add-mask::` du bundle
à envoyer sur stderr (pas dans `GITHUB_ENV`) ; `app/google-services.json`
requis pour `R.string.default_web_client_id` (Firebase) ; assertion du
test émulateur alignée sur le label `[verify-host]` (preuves beta.22).

Limites de preuve à garder en tête : l'exécution Alpine/Debian est
prouvée en CI sur x86 (émulateur) et, pour l'armeabi-v7a, sur l'appareil
réel de l'utilisateur en beta.22 (runtime inchangé par la fusion) ;
l'arm64-v8a est vérifié statiquement (ELF/pureté/signature) et côté
rootfs hôte, sans exécution CI possible — première installation sur
appareil arm64 à confirmer par l'utilisateur.

### Rectification Google Sign-In / connecteurs (2026-12-28)

Les APK 1.0.0 du run `52200584772` installent Alpine/Debian, mais la
connexion Google (écran de connexion **et** connecteur Google Workspace)
échoue après le choix du compte sur appareil réel. Cause confirmée par
les annotations du run `52243846895` : la clé persistante du bundle CI a

- SHA-1 `1D:66:E0:39:5D:57:5E:88:50:C4:C6:8B:83:26:72:2C:13:19:20:B5`
- SHA-256 `E7:BE:A7:6A:01:EC:3C:38:8C:20:AE:2C:E4:7D:48:E9:AC:3F:4A:88:81:CE:67:B6:3A:3B:12:7C:F1:DB:50:00`

alors que le client OAuth Android enregistré pour `com.nemesis.apk`
dans `app/google-services.json` (projet Firebase `nemesis-e0be2`)
déclare `7F:19:DF:49:68:C0:68:B8:3E:34:4E:0F:86:12:82:94:B0:84:70:D2`.
L'enregistrement ne contenait que l'empreinte du `debug.keystore`
(aperçu AI Studio en build debug) ; la clé de release CI y était
absente. Google (Credential Manager comme l'ancien `GoogleSignIn` des
connecteurs) exige la correspondance **package + SHA-1 de la clé de
signature** côté projet ; sans elle, le sélecteur de compte revient en
« annulation ».

**Résolution (2026-12-28)** : le propriétaire a ajouté les deux
empreintes de release ci-dessus aux empreintes de `com.nemesis.apk`
dans Firebase (`nemesis-e0be2`), en conservant la clé de release déjà
configurée dans les secrets CI — aucun changement de clé, aucun
rebuild nécessaire (le contrôle est côté serveur). Il a ensuite
installé les trois versions du run `52251951527` et confirmé la
**connexion Google réussie sur les trois** (armeabi-v7a, x86,
arm64-v8a). Les messages d'erreur de l'app distinguent toujours le
code 10 (developer error/OAuth) d'une vraie annulation (12501).

Hygiène différée (pas un bug runtime) : le `app/google-services.json`
versionné déclare encore l'empreinte debug `7f19…470d2` ; l'ajout en
console Firebase suffit au runtime. Un futur rafraîchissement du
fichier téléchargé depuis Firebase fera aussi disparaître l'annotation
CI `Google OAuth SHA1 mismatch` (qui compare au JSON du dépôt).
La CI sélectionne par ailleurs toujours automatiquement, parmi les
secrets présents, un keystore legacy dont l'empreinte correspondrait
à l'enregistrement du JSON ; la clé effectivement utilisée reste le
bundle de release.

## Validation du 2026-12-27 (run 52116633408, commit 607c660, beta.22/code 27) — preuves hôte

CI ARM-only verte (host checks + build armeabi-v7a). Artefact
`nemesis-32bit-armeabi-v7a` id 17978897732. Aucune release créée.

Correctif beta.22 (le crash post-installation persistait sur ARM32 réel
après beta.20/beta.21) : inversion de la confiance dans
`_bootstrap_tools`. Les **preuves système de fichiers du rootfs extrait**
(`_host_toolchain_proofs` : binaires présents via lstat, base paquets
apk/dpkg (bash/git/python3/nodejs/npm/sudo), `/etc/hostname`, entrée
`nemesis` dans `/etc/passwd`, `/etc/sudoers.d/90-nemesis`) sont désormais
le gate principal — aucune exécution guest ne peut les faire échouer.
Conséquences :

- rootfs déjà complet en reprise : **aucune commande guest relancée** ;
- commande paquets morte en 139/timeout/OSError après le travail :
  acceptée si les preuves hôte sont complètes ;
- contrôles d'exécution guest conservés en repli seulement si les
  fichiers ne prouvent pas tout (acceptés sur la sortie, comme avant) ;
- `_run_guest`/`_verify_run` encapsulent `OSError` en (127, message) ;
  seed CA best-effort (symlink remplacé).

Tests ajoutés/simulations locales : preuves hôte (dont symlink absolu
guest), zéro appel guest si rootfs complet, 139 paquets accepté,
OSError PRoot encapsulée, vérifications guest en OSError permanente →
RuntimeError propre listant les preuves manquantes. Suite
`test_mobile_agent` : 73 tests, 3 échecs préexistants sans rapport ;
suites CI 12/12.

**Confirmé fonctionnel par l'utilisateur sur l'appareil ARM32 réel**
(installation Alpine OK avec la beta.22). Ne pas régresser : ne jamais
refaire dépendre la fin d'installation d'une exécution guest (les
approches beta.20/beta.21 — checks guest consultatifs ou preuves par la
sortie guest — se sont révélées insuffisantes sur cet appareil, où les
processus guest segfaultent avant/après leur sortie). L'hypothèse
« copie Python Chaquopy périmée » avancée en beta.21 est abandonnée :
l'importer Chaquopy supprime l'arbre AssetFinder quand le ZIP de l'APK
change. Référence définitive : `_host_toolchain_proofs`.

## Validation du 2026-12-27 (run 52113373613, commit 7c7d56f, beta.21/code 26) — ARM-only

Pipeline réduite à **armeabi-v7a** (x86 gelé/stable, plus de leg x86 ni de
job émulateur) : host checks + build armeabi-v7a verts en ~4 min. Artefact
`nemesis-32bit-armeabi-v7a` id 17977479658. Aucune release créée.

Correctifs beta.21 (appareil ARM32 réel) : le journal montrait que
l'ancienne vérification combinée tournait encore (fragment `JS_OK` dans
la sortie du check requis, `python3` segfaulté en 4e processus) malgré
la beta.20 — copie Python Chaquopy potentiellement périmée après mise à
jour, ou ancien build toujours en place. Défenses ajoutées :

- vérifications requises post-installation transformées en **preuves par
  la sortie** isolées (outils via la sortie de `command -v`, hostname via
  `cat`, compte via `id`), acceptées même si le processus segfault (139)
  après avoir imprimé le résultat, 3 tentatives chacune ; seul l'absence
  de preuve échoue. L'exécution guest python/node reste consultative.
- au démarrage, les sources Python de l'app sont **recopiées depuis les
  assets de l'APK installé** vers l'extraction Chaquopy (`__pycache__`
  supprimés), avant `Python.start` : une mise à jour ne peut plus
  exécuter un ancien code Python extrait.

Tests hôte : suites ciblées 17/17 ; `test_mobile_agent` 69 tests avec les
3 échecs préexistants sans rapport. Retest physique ARM32 requis :
désinstaller l'ancien APK de test (signature éphémère différente ; ne pas
supprimer `/sdcard/Nemesis`), installer la beta.21, relancer l'installation
Alpine.

## Validation du 2026-12-27 (run 52110877764, commit cf9b477, beta.20/code 25)

CI complète verte : host checks, build `armeabi-v7a`, build `x86` et
émulateur x86 (Alpine + Debian) en succès. Artefacts du run :
`nemesis-32bit-x86` (id 17976887680) et `nemesis-32bit-armeabi-v7a`
(id 17976493076). Aucune GitHub release créée.

Correctif beta.20 : sur ARM32 réel, l'installation Alpine pouvait échouer
(code 139) à la vérification post-installation parce que le `python3` du
guest segfaultait sous PRoot alors que paquets, hostname, compte
`nemesis` et sudo passaient. Les contrôles d'exécution guest
python/node sont désormais consultatifs (journalisés `arm-python` /
`arm-node`, jamais bloquants), y compris sur le chemin de mise à jour de
volume existant. Test de régression ajouté. Le retest physique ARM32
reste nécessaire pour confirmer sur l'appareil de l'utilisateur.

Signature : les secrets Actions persistants n'étaient toujours pas
enregistrés à ce stade (permission API refusée au sandbox, HTTP 403) ;
suivre la procédure `scripts/ci/create-signing-key.sh` ci-dessus puis
relancer un build. D'ici là, le workflow utilise une clé éphémère par run.

## Validation du 2026-12-25 (run 51704886726, commit fcbaeed)

Job émulateur x86_64 API 29 (AVD pixel_4, 4096 Mo), APK **x86** 32-bit :
**succès complet** — `OK (1 test)` pour `alpineInstalls32Bit` (Alpine
3.22.8, 29 s) et `debianInstalls32Bit` (Debian 13 trixie, 187 s), plus le
test Debian historique. Les assertions couvrent l'installation réelle via
`proot_runtime` (téléchargement, vérification SHA-256/signatures,
extraction, paquets, utilisateur `nemesis`, sudo) puis l'exécution
(`id`, `node`, `git`, `dpkg`, Python 3 en `PTR=4`).

Correctifs nécessaires, trouvés grâce aux commentaires de diagnostic du
commit :

- **Alpine x86** : miroir local signé (loopback) aussi sur x86, plus
  3 tentatives pour l'étape paquets (un échec transitoire de
  `main/APKINDEX` tuait toute l'installation, code 34 observé sur
  appareil réel).
- **Debian** : `dpkg --configure -a` encadrant l'installation ;
  `--link2symlink` de PRoot pour Debian uniquement (la création de
  hardlink échoue avec `EACCES` sous PRoot, ce qui empêchait dpkg de
  créer son backup `status-old`) ; `chmod 0440` sur tous les fragments
  `sudoers.d` avant `visudo -c` ; marqueur `.nemesis-rootfs-ready` :
  la version `13 (Trixie)` ne doit plus être tronquée en `13`.

Limites restantes : l'APK `armeabi-v7a` n'est pas exécutable sur les
runners GitHub x86_64 — il est vérifié statiquement (pureté ABI, ELF,
signature) et le rootfs armhf est contrôlé sur l'hôte CI, mais
l'exécution ARM32 réelle reste à confirmer sur appareil physique.

## Correctifs appareils réels (2026-12-25, retours utilisateur)

- **Vérification post-installation tolérante aux crashes** : sur un ARM32
  réel, `sudo` répondait `root` puis un processus auxiliaire segfaultait
  (exit 139) et faisait échouer toute l'installation. La vérification est
  maintenant scindée (requis ×2 tentatives ; sudo isolé ×3 tentatives,
  succès accepté si la sortie « root » est produite même si le processus
  meurt ensuite) et les timeouts du bootstrap suivent la même boucle de
  réessai que les échecs d'exit.
- **Activation du rootfs sans `renameat2`** : sur un x86 réel, l'activation
  échouait avec `[Errno 38] Function not implemented` (ENOSYS : vieux
  noyau < 3.15 ou seccomp Android). Repli sur un rename simple gardé par
  une double vérification de non-existence de la cible ; le staging est
  conservé en cas d'échec, une nouvelle tentative d'installation reprend
  sans retélécharger le rootfs.
