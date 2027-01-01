#!/usr/bin/env bash
# Uruchamiane przez GitHub Actions: klucz, nagrania, testy, plik APK i wydanie.
set -euo pipefail

# Klucz powstaje raz i zostaje w repozytorium, żeby Karoo przyjmowało kolejne wersje.
if [ ! -f signing/trener.jks ]; then
  mkdir -p signing
  keytool -genkeypair -keystore signing/trener.jks -storepass trener-zakretow -keypass trener-zakretow \
    -alias trener -keyalg RSA -keysize 2048 -validity 12000 -dname "CN=Trener zakretow"
  git config user.name "github-actions[bot]"
  git config user.email "41898282+github-actions[bot]@users.noreply.github.com"
  git add signing/trener.jks
  git commit -m "Klucz podpisu"
  git push
fi

# Naturalny polski głos, a gdy się nie uda, prosty głos zapasowy.
sudo apt-get update -qq
sudo apt-get install -y -qq ffmpeg python3-venv
python3 -m venv /tmp/py
py=/tmp/py/bin/python
if $py -m pip install -q piper-tts==1.9.2 &&
  $py -m piper_tts.download_voices pl_PL-gosia-medium --download-dir /tmp/glos &&
  $py tools/nagrania.py /tmp/glos/pl_PL-gosia-medium.onnx; then
  echo "Głos: naturalny"
elif [[ "$(cat app/wersja.txt)" != *-* ]]; then
  # Wydanie z głosem zapasowym już raz trafiło na Karoo. Lepiej nie wydać nic.
  echo "::error::Brak naturalnego głosu, nie wydaję"
  exit 1
else
  echo "::warning::Naturalny głos niedostępny, używam zapasowego"
  $py -m pip install -q espeakng-loader
  $py tools/nagrania.py espeak
fi

read -r _ wersja < app/wersja.txt
tag="v$GITHUB_RUN_NUMBER"

# Wersja z dopiskiem „-proba” ma tylko obrazki i dziennik. Karoo jej nie widzi.
if [[ "$wersja" == *-* ]]; then
  gradle --no-daemon testReleaseUnitTest assembleRelease manifestKaroo --continue > dziennik.txt 2>&1 || echo "NIEUDANE" >> dziennik.txt
  tar czf podglad.tgz dziennik.txt $(ls -d app/build/podglad app/build/test-results app/build/outputs/apk/release/app-release.apk 2>/dev/null)
  gh release create "$tag" podglad.tgz --prerelease --title "Próba $wersja" --notes "Wersja robocza, nie do instalacji."
  exit 0
fi

gradle --no-daemon testReleaseUnitTest assembleRelease manifestKaroo

cp app/build/outputs/apk/release/app-release.apk trener-zakretow.apk
cp app/build/karoo/manifest.json manifest.json
gh release create "$tag" trener-zakretow.apk manifest.json \
  --title "Osobisty trener $wersja" \
  --notes "Na iPhonie przytrzymaj plik trener-zakretow.apk, wybierz Udostępnij, a potem Hammerhead."

# Sprzątanie wersji roboczych.
gh release list --limit 50 --json tagName,isPrerelease --jq '.[] | select(.isPrerelease) | .tagName' |
  while read -r old; do gh release delete "$old" --cleanup-tag --yes; done
