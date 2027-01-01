# Mémoire d'agent — Production des binaires 32-bit (armeabi-v7a ; x86 gelé)

> Objet : reproduire en quelques minutes des APK 32-bit dont Alpine et
> Debian s'installent sans erreur, sans repasser par les jours de
> diagnostic déjà dépensés. Contexte validé le **2026-12-25** : run CI
> `51830875623` vert (émulateur), puis **confirmé par l'utilisateur sur
> appareils réels x86 ET ARM32** : les deux versions fonctionnent.
> **Mise à jour 2026-12-27** : le crash post-installation ARM32, revenu
> avec la beta.19 (merge `main`), est **définitivement corrigé en
> beta.22 (run `52116633408`) et confirmé fonctionnel par l'utilisateur
> sur l'appareil ARM32 réel** (installation Alpine OK). Voir ligne 8 du
> tableau §2 : ne plus jamais faire dépendre la fin d'installation d'une
> exécution guest. **1.0.0 (2026-12-28, run `52200584772`)** : sur
> `main` fusionné (`c7ddbae`), pipeline de nouveau complète —
> armeabi-v7a + x86 + arm64-v8a signés avec le **bundle unique**
> `NEMESIS_SIGNING_BUNDLE_B64` (confirmé : aucune annotation éphémère),
> émulateur x86 restauré (Alpine OK 47 s, Debian OK 660 s). Connexion
> Google confirmée par l'utilisateur sur les 3 versions après ajout
> des empreintes de release dans Firebase (2026-12-28).
>
> Voir aussi `docs/BUILD-32BIT-CI.md` (workflow détaillé) et les règles
> du dépôt dans `AGENTS.md` (aucun secret/token dans Git, ne jamais
> désinstaller/effacer sans sauvegarde vérifiée).

## 1. Méthode rapide (checklist)

1. **Ne pas fabriquer d'APK en local ni d'embarqué.** Les environnements
   se téléchargent *après* l'installation de l'APK (méthode historique,
   aucun rootfs dans l'APK). Deux APK séparés, un seul ABI chacun :
   Depuis la 1.0.0, trois APK par run : armeabi-v7a, x86 et arm64-v8a
   (`nemesis-32bit-<abi>`), même clé de signature pour les trois.
2. **Utiliser le workflow existant** `.github/workflows/build-32bit-apks.yml`.
   Un push sur `arena/**` le déclenche (le `workflow_dispatch` ne marche
   que depuis la branche par défaut). Jobs : `verify-host`
   (`scripts/ci/verify_rootfs.py` + tests Python, rootfs des 3 ABI) →
   `build` ×3 ABI (`-PnemesisAbis=<abi> :app:assembleRelease` +
   androidTest, `scripts/ci/verify_apk.py` étendu arm64 : classe ELF 2,
   machine 183) → `emulator-x86` (installe Alpine **et** Debian dans
   l'app sur l'émulateur API 29, APK x86).
3. **Lire les commentaires de commit du run** : c'est la seule source de
   vérité accessible hors CI (les logs/téléchargements d'artefacts
   échouent depuis le sandbox). Ordre attendu : precheck → Alpine →
   logcat/dmesg → Debian. Exiger `OK (1 test)` + ligne `proof=` pour
   chaque distro avant de livrer.
4. **CI ne prouve que le x86.** L'armeabi-v7a n'est que vérifié
   statiquement (pureté ABI/ELF/signature, rootfs armhf sur l'hôte) :
   la validation d'exécution ARM32 se fait sur l'appareil réel.
5. **Livraison = artefacts du run** (`nemesis-32bit-<abi>`) ; le build
   ne crée jamais de release — la publication (v1.0.0, v1.0.1, v1.0.2, v1.0.3, v1.0.4, v1.0.5) est un
   transfert manuel d'artefacts validés via
   `publish-1.0.0-release.yml`, sans rebuild, à la demande du
   propriétaire.
6. **Signature** : le secret **unique** `NEMESIS_SIGNING_BUNDLE_B64`
   (bundle JSON : keystore + mots de passe + alias + type) est en place
   et **confirmé utilisé** depuis la 1.0.0 (aucune annotation éphémère
   sur les jobs build) : les 3 APK d'un run et tous les runs suivants
   partagent la même clé → mises à jour installables par-dessus. Sans
   ce secret, fallback éphémère par run (désinstallation requise).
   Le bundle de secours est dans `nemesis-signing-backup/` (ignoré Git).
   Empreintes de cette clé de release, enregistrées dans Firebase
   `nemesis-e0be2` (`com.nemesis.apk`) le 2026-12-28 : SHA-1
   `1D:66:E0:39:5D:57:5E:88:50:C4:C6:8B:83:26:72:2C:13:19:20:B5`,
   SHA-256
   `E7:BE:A7:6A:01:EC:3C:38:8C:20:AE:2C:E4:7D:48:E9:AC:3F:4A:88:81:CE:67:B6:3A:3B:12:7C:F1:DB:50:00`.
   Sans cet enregistrement, Google Sign-In et le connecteur Workspace
   reviennent en « annulation » après le choix du compte. L'empreinte
   `7f19…470d2` du `google-services.json` versionné est celle du
   `debug.keystore` AI Studio, pas une clé de release.

Prérequis CI déjà dans le workflow (ne pas retirer) : Java 21,
**Python 3.11** (exigé par Chaquopy), SDK `platforms;android-36`,
`build-tools;36.0.0`, `ndk;27.3.13750724`, `ndk;28.2.13676358`,
`cmake;3.22.1`, retry Gradle unique (résolution de plugin transitoire).

## 2. Bugs rencontrés → causes → correctifs (à ne pas réintroduire)

| # | Symptôme | Cause racine | Correctif (fichiers) |
|---|----------|--------------|----------------------|
| 1 | Alpine x86 : échec code 34, `WARNING: fetching …/main/APKINDEX.tar.gz temporary error`, tous les paquets « no such package » | Le guest récupérait les index/packages en direct sur le CDN : un seul échec transitoire tuait tout | Miroir local **loopback signé** aussi sur x86 (l'hôte Android télécharge en HTTPS vérifié, le guest ne parle qu'à `127.0.0.1`) + **3 tentatives** sur l'étape paquets (idempotente). `proot_runtime.py`, `alpine_install_transport.py` |
| 2 | Debian : `dpkg: error creating new backup file '/var/lib/dpkg/status-old': Permission denied`, puis apt refuse tout (« dpkg was interrupted ») | `linkat()` échoue en `EACCES` sous PRoot (i686) alors que touch/cp/mv/O_EXCL passent ; dpkg crée son backup par hardlink | PRoot **`--link2symlink`** (traduit link→symlink) pour **Debian uniquement** : bootstrap, `_run_guest`, exécution, terminal, preview (`_launch(..., link2symlink=...)`). + `dpkg --configure -a` encadrant l'installation pour résorber les transactions interrompues |
| 3 | Debian : `visudo` — `/etc/sudoers.d/README: bad permissions, should be mode 0440` | Les fichiers installés par dpkg sous PRoot héritent de l'umask Android (077) | `chmod 0440 /etc/sudoers /etc/sudoers.d/*` dans l'étape identité (commune Alpine+Debian) avant `visudo -c` |
| 4 | Debian installée mais l'app la croit « jamais prête » (échec sans message) | `_mark_toolchain_ready` réécrivait le marqueur avec `split()[0]` : version `13 (Trixie)` tronquée en `13`, `_is_ready` ne matchait plus jamais | Extraire la version par `rsplit(None, 1)` (la taille est le *dernier* token) + tolérer les marqueurs déjà corrompus dans `_is_ready`/`_installed_size_cached` (`_marker_matches`). **Leçon : une version peut contenir des espaces.** |
| 5 | ARM32 réel : « Vérification post-installation échouée (code 139) », segfault *après* un `sudo` fonctionnel (`root` imprimé) | Un processus auxiliaire su/sudo meurt (signal 11) pendant le cleanup ; l'ancien verify mono-tentative faisait échouer toute l'installation | Verify **scindé** : requis (outils/hostname/compte, 2 essais) + sudo isolé (3 essais, succès accepté si la sortie contient `root` même si exit ≠ 0) ; les timeouts suivent la même boucle de retry (code 124). **Historique** : cette ligne ne couvre que sudo — la correction définitive et complète est la ligne 8 (beta.22, preuves hôte) |
| 6 | x86 réel : `[Errno 38] Function not implemented` à l'activation du rootfs Alpine | `renameat2(RENAME_NOREPLACE)` absent (noyau < 3.15) ou bloqué par le seccomp Android | Repli dans `_activate_rootfs` : rename simple **gardé** (double vérification cible absente, jamais d'écrasement) sur ENOSYS/EINVAL/EOPNOTSUPP ou wrapper absent ; le staging est conservé → la reprise ne retélécharge pas |
| 7 | APK x86 « ne s'installe pas » sur l'appareil | Signature éphémère du run ≠ clé de la beta.17.1 déjà installée (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`), pas un problème d'ABI | Désinstaller l'ancien build avant (ou définir les secrets keystore du dépôt). Ne pas conclure « ABI incompatible » sans le message d'installation exact |
| 8 | **ARM32 réel (beta.19→beta.22) : crash persistant « Vérification post-installation échouée (code 139) » alors que tout est installé** (paquets, hostname, compte, sudo OK ; `python3`/`node` guest segfaultent sous PRoot, avant ou après sortie) | **Cause définitive** : sur cet appareil, les processus guest meurent sous PRoot de façon imprévisible (avant de produire leur sortie, ou après). Tout gate fondé sur une **exécution guest** (code retour, ou même sortie produite) peut donc échouer sur une installation réussie. Les tentatives beta.20 (check python/node consultatif mais requis toujours guest) et beta.21 (preuves par la sortie guest + refresh Chaquopy) étaient **insuffisantes** ; l'hypothèse « copie Chaquopy périmée » est **fausse** (l'importer supprime l'arbre AssetFinder quand le ZIP de l'APK change) | **Preuves hôte = système de fichiers** (`_host_toolchain_proofs` dans `proot_runtime.py`) : présence lstat des binaires, base paquets apk/dpkg, `/etc/hostname`, entrée `nemesis` dans `/etc/passwd`, sudoers.d — testées **sans exécuter le guest**. Rootfs complet → aucune commande guest relancée ; commande paquets morte (139/timeout/OSError) après le travail → acceptée si preuves complètes ; contrôles guest en repli seulement. `_run_guest`/`_verify_run` encapsulent `OSError` en (127, msg). **Validé sur ARM32 réel par l'utilisateur (beta.22, run `52116633408`). Ne pas revenir aux gates guest.** |

## 3. Pièges CI / émulateur (déjà résolus — ne pas revenir en arrière)

- **AVD jamais créé** : avdmanager demande un profil matériel et rejette
  la réponse `no` (« no is not a valid reply ») → répondre par des lignes
  vides (`yes '' | avdmanager create … -d pixel_4 --force`), épingler
  `ANDROID_AVD_HOME=$HOME/.android/avd` et **vérifier** que `ci29.ini`
  existe avant de lancer l'émulateur.
- **Crashs aléatoires « System has crashed » en émulateur** : sur le
  profil minimal par défaut (320×640), `system_server` mourait par OOM
  Java (growth limit 16 Mo) dans un thread sans rapport. Correctif :
  profil `pixel_4` + `-memory 4096`.
- **Runs qui ne finissent jamais** : `adb wait-for-device` attend
  indéfiniment si l'émulateur est mort au démarrage, et GNU `timeout`
  sans `-k` ne tue pas un processus qui ignore SIGTERM. → **tout**
  appel `adb`/`sdkmanager`/`avdmanager` du job émulateur est borné par
  `timeout -k 30 …`, `am instrument` tué à 2400 s (Alpine) / 2700 s
  (Debian), force-stop entre les distros, attente de récupération bornée.
- **File d'attente par branche** : un run en cours bloque les suivants
  (`concurrency` par ref, sans annulation). Pousser un correctif
  remplace le run *en attente*, jamais celui *en cours* ; un job
  émulateur vit au maximum 180 min. L'annulation par l'API est refusée
  au token du sandbox (403) : ne pas compter dessus.
- **Sandbox** : pas de Java/SDK/adb, téléchargements de rootfs/logs/
  artefacts en échec (EOF) — les vérifications rootfs et les motifs
  d'erreur se vivent sur l'hôte GitHub et dans les commentaires de
  commit (`scripts/ci/post_commit_comment.py`).
- Côté tests Android : utiliser `InstrumentationRegistry.getArguments()`
  (pas `.arguments`) et envelopper les résultats Python en
  `json.dumps` avant de les lire côté Kotlin.

## 4. Invariants à préserver

- `PRoot --link2symlink` : **Debian uniquement** (Alpine/apk garde de
  vrais hardlinks ; le mécanisme est vérifié présent dans les 4 builds
  PRoot `jniLibs`).
- Toute nouvelle étape d'installation doit être **idempotente et
  reprenable** : rootfs conservé en cas d'échec, reprise au stade
  paquets sans retélécharger l'archive.
- **La fin d'installation ne doit jamais dépendre d'une exécution
  guest** (ARM32 réel : les processus guest segfaultent sous PRoot avant
  ou après leur sortie). Gate = preuves système de fichiers du rootfs
  (`_host_toolchain_proofs`) ; les contrôles guest sont consultatifs ou
  repli. Toute nouvelle vérification doit réessayer et tolérer un crash
  après production de la sortie, sans condamner une installation
  réussie. Correctif de référence : beta.22 (ligne 8).
- Aucune release créée par le build (publications manuelles
  propriétaires uniquement, voir §1.5), aucun secret dans le dépôt,
  aucune donnée de l'appareil (`/sdcard/Nemesis`, session DeepSeek)
  touchée par les tests.
