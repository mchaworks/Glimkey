#!/data/data/com.termux/files/usr/bin/bash
set -e
cd "$(dirname "$0")"

# akses storage
[ -d ~/storage/shared ] || { termux-setup-storage; sleep 3; }
DIR=~/storage/shared/glimpush

# deteksi / buat folder
if [ -d "$DIR" ]; then
  echo "✓ Folder glimpush sudah ada: $DIR"
else
  mkdir -p "$DIR"
  echo "✓ Folder glimpush dibuat: $DIR"
fi
mkdir -p "$DIR/terpakai"

# tunggu zip dulu, baru cek yang paling baru
while true; do
  echo
  read -p "Masukkan zip update ke folder glimpush di storage, lalu tekan Enter... " _

  mapfile -t ZIPS < <(
    find "$DIR" -maxdepth 1 -name '*.zip' -printf '%T@ %p\n' 2>/dev/null \
      | sort -rn | cut -d' ' -f2-
  )
  [ ${#ZIPS[@]} -gt 0 ] && break
  echo "✗ Belum ada file .zip di folder glimpush."
done

echo
echo "Zip ditemukan (terbaru di atas):"
for i in "${!ZIPS[@]}"; do
  T=$(date -r "${ZIPS[$i]}" '+%d-%m-%Y %H:%M:%S')
  if [ "$i" -eq 0 ]; then
    echo "  ▶ $(basename "${ZIPS[$i]}")  [$T]  ← TERBARU, dipakai"
  else
    echo "    $(basename "${ZIPS[$i]}")  [$T]"
  fi
done
ZIP="${ZIPS[0]}"

# ekstrak & timpa repo
TMP=$(mktemp -d)
unzip -q "$ZIP" -d "$TMP"
SRC=$(echo "$TMP"/*/)
[ -d "$SRC" ] || SRC="$TMP/"
rsync -a --delete --exclude='.git' --exclude='glimpush.sh' "$SRC" .
rm -rf "$TMP"

# input versi
while true; do
  echo
  read -p "Input versi (format: MAJOR.MINOR.PATCH, contoh 1.3.0): " V
  V="${V#v}"
  [[ "$V" =~ ^[0-9]+\.[0-9]+(\.[0-9]+)?$ ]] && break
  echo "✗ Format salah. Contoh: 1.3.0 atau 1.3"
done
TAG="v$V"

# commit & push
git add -A
git diff --cached --quiet || git commit -m "Release $TAG"
git push origin main

if git ls-remote --tags origin | grep -q "refs/tags/$TAG$"; then
  read -p "Tag $TAG sudah ada, timpa? (y/N) " A
  [ "$A" = y ] || { echo "Dibatalkan."; exit 1; }
  git tag -f "$TAG"
  git push -f origin "$TAG"
else
  git tag "$TAG"
  git push origin "$TAG"
fi

mv "$ZIP" "$DIR/terpakai/"
echo
echo "✓ Selesai. GitHub Actions build $TAG, cek tab Releases sekitar 3-5 menit lagi."
