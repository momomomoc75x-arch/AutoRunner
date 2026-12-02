#!/data/data/com.termux/files/usr/bin/bash
cd ~/AutoRunner
pkg update -y && pkg upgrade -y
git add .
git commit -m "${1:-update}" || echo "مفيش تغييرات"
git push
sleep 10
gh run watch $(gh run list --limit 1 --json databaseId -q '.[0].databaseId') --exit-status
rm -rf ~/storage/downloads/AutoRunner-apk
gh run download -n AutoRunner-apk -D ~/storage/downloads/AutoRunner-apk
echo "الـ APK جاهز في Download/AutoRunner-apk"
