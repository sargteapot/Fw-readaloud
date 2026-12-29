#!/data/data/com.termux/files/usr/bin/bash
# Run as a file: curl -fL URL -o "$TMPDIR/fw-readaloud-setup.sh" && bash "$TMPDIR/fw-readaloud-setup.sh"
set -euo pipefail
umask 077
repo=sargteapot/Fw-readaloud
dir="$HOME/.fw-signing/readaloud"
trap 'unset GH_TOKEN FW_READALOUD_PASS' EXIT
if command -v pkg >/dev/null; then
  export DEBIAN_FRONTEND=noninteractive
  pkg install -y -o Dpkg::Options::=--force-confold gh openjdk-21 apksigner openssl-tool python curl coreutils
fi
for cmd in gh keytool openssl python3 curl base64 sha256sum apksigner; do
  command -v "$cmd" >/dev/null || { echo "Missing required tool: $cmd"; exit 1; }
done
if ! gh auth status >/dev/null 2>&1; then
  printf 'Paste your GitHub token (hidden), then press Enter: ' >/dev/tty
  IFS= read -rs GH_TOKEN </dev/tty
  printf '\n' >/dev/tty
  export GH_TOKEN
fi
gh api "repos/$repo" --jq 'if .permissions.admin then .full_name else error("Repository admin access is required for signing setup") end'
remote_pin=$(gh api "repos/$repo/actions/variables" --jq '.variables[] | select(.name=="FW_READALOUD_SIGNER_SHA256") | .value')
public_pin=$(gh api "repos/$repo/contents/fw-app.json" --jq .content | base64 -d | python3 -c 'import json,sys; print(json.load(sys.stdin)["certificateSha256"])')
if [ "$public_pin" != SET_BY_PRIVATE_SIGNING_SETUP ] && [[ ! "$public_pin" =~ ^[a-f0-9]{64}$ ]]; then echo "Invalid existing public signer. Stopping."; exit 1; fi
secret_names=$(gh secret list --repo "$repo" --json name --jq '.[].name')
if [ -n "$remote_pin" ] && [[ ! "$remote_pin" =~ ^[a-f0-9]{64}$ ]]; then echo 'Invalid existing signer configuration. Stopping without changing it.'; exit 1; fi
if [ ! -d "$dir" ] && [ -n "$remote_pin" ]; then
  # GitHub secrets cannot be downloaded. Reuse them in CI without replacing the key.
  for name in FW_READALOUD_KEYSTORE_B64 FW_READALOUD_STORE_PASSWORD; do
    grep -Fxq "$name" <<< "$secret_names" || { echo 'Existing signing is incomplete. Recover the original private key; do not generate a replacement.'; exit 1; }
  done
  pin="$remote_pin"
  echo 'Reusing the permanent signing key already stored in GitHub.'
else
  if [ ! -d "$dir" ]; then
    existing=$(gh release list --repo "$repo" --limit 1)
    [ -z "$existing" ] || { echo 'Existing release found. Recover its original signing key first.'; exit 1; }
    [ -z "$secret_names" ] || { echo 'Existing secrets found without a signer pin. Recover the original setup first.'; exit 1; }
    mkdir -p "$HOME/.fw-signing"
    mkdir -m 700 "$dir"
    openssl rand -hex 32 > "$dir/key-password"
  fi
  test -s "$dir/key-password" || { echo 'Incomplete local signing folder. Stopping without replacing it.'; exit 1; }
  export FW_READALOUD_PASS="$(cat "$dir/key-password")"
  if [ ! -f "$dir/readaloud.p12" ]; then
    [ -z "$remote_pin" ] && [ -z "$secret_names" ] || { echo 'A key was already configured remotely. Recover it before continuing.'; exit 1; }
    keytool -genkeypair -keystore "$dir/readaloud.p12" -storetype PKCS12 -storepass:env FW_READALOUD_PASS -keypass:env FW_READALOUD_PASS -alias readaloud -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=FW Read Aloud,O=Ford Walls,C=NZ'
  fi
  pin=$(keytool -exportcert -keystore "$dir/readaloud.p12" -storepass:env FW_READALOUD_PASS -alias readaloud | openssl dgst -sha256 -r | cut -d ' ' -f 1)
  [ -z "$remote_pin" ] || [ "$pin" = "$remote_pin" ] || { echo 'Local and remote signing keys differ. Stopping without replacing either.'; exit 1; }
  [ "$public_pin" = SET_BY_PRIVATE_SIGNING_SETUP ] || [ "$pin" = "$public_pin" ] || { echo 'Local key differs from the published permanent signer. No remote keys changed.'; exit 1; }
  printf '%s\n' "$pin" > "$dir/certificate-sha256"
  base64 -w0 "$dir/readaloud.p12" | gh secret set FW_READALOUD_KEYSTORE_B64 --repo "$repo"
  gh secret set FW_READALOUD_STORE_PASSWORD --repo "$repo" < "$dir/key-password"
  gh variable set FW_READALOUD_SIGNER_SHA256 --repo "$repo" --body "$pin"
  unset FW_READALOUD_PASS
  echo "Permanent key backed up privately on this phone: $dir"
fi
# Activate the public certificate marker without uploading private signing material.
tmp=$(mktemp -d)
gh api "repos/$repo/contents/fw-app.json" > "$tmp/marker.json"
PIN="$pin" python3 - "$tmp" <<'PY'
import base64,json,os,pathlib,sys
p=pathlib.Path(sys.argv[1]); row=json.loads((p/'marker.json').read_text())
marker=json.loads(base64.b64decode(row['content']))
pin=os.environ['PIN']; current=marker.get('certificateSha256')
if current not in ('SET_BY_PRIVATE_SIGNING_SETUP',pin): raise SystemExit('The public marker is pinned to a different key. No changes made.')
(p/'changed').write_text('yes' if current!=pin else 'no')
marker['certificateSha256']=pin
body={'message':'Activate permanent Read Aloud signing identity','sha':row['sha'],'branch':'main','content':base64.b64encode((json.dumps(marker,indent=2,ensure_ascii=False)+'\n').encode()).decode()}
(p/'request.json').write_text(json.dumps(body))
PY
if [ "$(cat "$tmp/changed")" = yes ]; then
  gh api --method PUT "repos/$repo/contents/fw-app.json" --input "$tmp/request.json" --jq '.commit.sha'
else
  gh workflow run android.yml --repo "$repo" --ref main
fi
# Track a build for the exact current source revision; never download a stale release.
head=$(gh api "repos/$repo/git/ref/heads/main" --jq '.object.sha')
echo 'Waiting for the signed build to appear…'
run=''
for attempt in $(seq 1 36); do
  run=$(gh run list --repo "$repo" --workflow android.yml --commit "$head" --limit 10 --json databaseId,event --jq '[.[] | select(.event != "pull_request")][0].databaseId // empty')
  [ -z "$run" ] || break
  sleep 5
done
[ -n "$run" ] || { echo "Build did not appear. Check https://github.com/$repo/actions"; exit 1; }
gh run watch "$run" --repo "$repo" --exit-status --interval 10
number=$(gh api "repos/$repo/actions/runs/$run" --jq '.run_number')
tag="v0.1.$((number - 1))-alpha"
out="$HOME/FW-ReadAloud"
mkdir -p "$out"
apk="FW-ReadAloud-$number.apk"
gh release download "$tag" --repo "$repo" --pattern "$apk" --pattern "$apk.sha256" --dir "$out" --clobber
(cd "$out"; sha256sum -c "$apk.sha256")
# Fetch the verifier at the exact built revision, and verify the APK signer independently.
curl --fail --silent --show-error --location "https://raw.githubusercontent.com/$repo/$head/tools/verify-apk.py" -o "$tmp/verify-apk.py"
python3 "$tmp/verify-apk.py" "$out/$apk" "$pin"
rm -rf "$tmp"
echo "Signed app ready: $out/$apk"
# A catalogue publish is optional if this token has Hub Actions access; the normal scan also discovers it.
if gh workflow run publish-catalogue.yml --repo sargteapot/Fw-hubapp --ref main >/dev/null 2>&1; then
  echo 'FW catalogue refresh requested.'
else
  echo 'The FW catalogue will pick up this signed release on its normal scan.'
fi
if command -v termux-open >/dev/null; then
  termux-open --view --content-type application/vnd.android.package-archive "$out/$apk"
fi
echo 'Android may ask you to confirm installation. Future updates are built in under Options.'
