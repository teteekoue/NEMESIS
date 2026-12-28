#!/usr/bin/env bash
# =============================================================================
# NEMESIS — création UNIQUE de la clé de signature des APK + enregistrement
# dans les secrets GitHub Actions du dépôt.
#
# À lancer UNE fois, sur une machine de confiance (ou un Codespace) où tu es
# authentifié avec `gh` (GitHub CLI) :
#
#     bash scripts/ci/create-signing-key.sh
#
# Centre de sécurité :
#  - le keystore et le mot de passe générés ne sont JAMAIS écrits dans le
#    dépôt et jamais affichés pendant la génération ;
#  - le mot de passe n'est montré qu'à la toute fin, dans TON terminal, pour
#    que tu le copies dans ton gestionnaire de mots de passe ;
#  - le fichier généré par défaut est hors du dépôt ($HOME/nemesis-signing.jks) ;
#  - le script refuse d'écraser un keystore existant.
#
# Après exécution : tous les builds CI sont signés avec cette clé et peuvent
# s'installer les uns par-dessus les autres (mise à jour normale).
# SAUVEGARDE OBLIGATOIRE : copie le fichier keystore + le mot de passe dans un
# endroit sûr (gestionnaire de mots de passe / support hors ligne). Si cette
# clé est perdue, les prochains APK ne pourront plus être installés
# par-dessus ceux-ci (désinstallation forcée pour les utilisateurs).
# =============================================================================
set -euo pipefail
umask 077

ALIAS="${NEMESIS_KEY_ALIAS:-upload}"
KEYSTORE="${NEMESIS_KEYSTORE_OUT:-$HOME/nemesis-signing.jks}"

echo "== NEMESIS — création de la clé de signature =="
echo "Dépôt      : ${GITHUB_REPOSITORY:-<détecté via gh>}"
echo "Keystore   : $KEYSTORE"
echo "Alias      : $ALIAS"
echo

if [ -e "$KEYSTORE" ]; then
  echo "ERREUR : $KEYSTORE existe déjà. Le script refuse d'écraser une clé."
  echo "Choisis un autre chemin : NEMESIS_KEYSTORE_OUT=/chemin/autre.jks bash $0"
  exit 1
fi
command -v gh >/dev/null 2>&1 || { echo "ERREUR : GitHub CLI (gh) introuvable. Installe-le puis relance."; exit 1; }
command -v openssl >/dev/null 2>&1 || { echo "ERREUR : openssl introuvable."; exit 1; }
command -v python3 >/dev/null 2>&1 || { echo "ERREUR : python3 introuvable (requis pour le bundle)."; exit 1; }
gh auth status >/dev/null 2>&1 || { echo "ERREUR : gh non authentifié. Lance : gh auth login"; exit 1; }

REPO="${GITHUB_REPOSITORY:-$(gh repo view --json nameWithOwner -q .nameWithOwner)}"
echo "Dépôt cible : $REPO"
echo

TMPD="$(mktemp -d)"
trap 'rm -rf "$TMPD"' EXIT
PASS_FILE="$TMPD/store-password.txt"
openssl rand -base64 36 > "$PASS_FILE"
chmod 600 "$PASS_FILE"

# --- Génération du keystore (keytool si présent, sinon PKCS12 via openssl) --
if command -v keytool >/dev/null 2>&1; then
  echo "Génération avec keytool…"
  STORE_TYPE="JKS"
  keytool -genkeypair -keystore "$KEYSTORE" -alias "$ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=NEMESIS,O=NEMESIS,C=TG" \
    -storepass "$(cat "$PASS_FILE")" -keypass "$(cat "$PASS_FILE")" >/dev/null 2>&1
else
  echo "Génération avec openssl (PKCS12)…"
  STORE_TYPE="PKCS12"
  openssl req -x509 -newkey rsa:2048 \
    -keyout "$TMPD/key.pem" -out "$TMPD/cert.pem" \
    -days 10000 -nodes -subj "/CN=NEMESIS/O=NEMESIS/C=TG" \
    -passout "file:$PASS_FILE" >/dev/null 2>&1
  openssl pkcs12 -export -inkey "$TMPD/key.pem" -in "$TMPD/cert.pem" \
    -name "$ALIAS" -out "$KEYSTORE" \
    -passout "file:$PASS_FILE" >/dev/null 2>&1
  rm -f "$TMPD/key.pem" "$TMPD/cert.pem"
fi
chmod 600 "$KEYSTORE"
echo "Keystore créé : $KEYSTORE"
echo

# --- Enregistrement dans l'unique secret GitHub Actions (bundle) ----------
echo "Enregistrement du secret unique sur $REPO…"
python3 - "$KEYSTORE" "$PASS_FILE" "$ALIAS" "$STORE_TYPE" "$TMPD/bundle.txt" <<'PY'
import base64, json, sys
password = open(sys.argv[2]).read().strip()
bundle = {
    "keystore_b64": base64.b64encode(open(sys.argv[1], "rb").read()).decode(),
    "store_password": password,
    "key_password": password,
    "alias": sys.argv[3],
    "store_type": sys.argv[4],
}
open(sys.argv[5], "w").write(base64.b64encode(json.dumps(bundle).encode()).decode())
PY
gh secret set NEMESIS_SIGNING_BUNDLE_B64 --repo "$REPO" < "$TMPD/bundle.txt"
echo "Secret unique NEMESIS_SIGNING_BUNDLE_B64 enregistré."
echo

# --- Vérification (noms seulement, jamais les valeurs) -----------------------
echo "Secrets présents sur le dépôt :"
gh secret list --repo "$REPO" || true
echo

echo "======================================================================"
echo "SAUVEGARDE — à faire maintenant, hors de ce terminal :"
echo "  1. Copie le fichier  : $KEYSTORE"
echo "  2. Copie le mot de passe ci-dessous dans ton gestionnaire."
echo "  3. Ne commite JAMAIS ce fichier dans Git (il est hors dépôt)."
echo "----------------------------------------------------------------------"
echo "MOT DE PASSE DU KEYSTORE (copie-le maintenant) :"
cat "$PASS_FILE"
echo
echo "======================================================================"
echo "Terminé. Le prochain build CI utilisera cette clé : les APK seront"
echo "installables les uns par-dessus les autres (penser à augmenter"
echo "versionCode à chaque publication)."
