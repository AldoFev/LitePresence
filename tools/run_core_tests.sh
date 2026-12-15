#!/usr/bin/env bash
# Menguji paket dev.litepresence.core (JVM biasa, tanpa Android): parser JSON, klien WebSocket, dan Gateway.
# Gateway diuji melawan server Discord tiruan berbahasa Python (implementasi RFC 6455 yang independen dari kode Java).
# Perlu: JDK 17+ dan python3. Hasil akhir: "SEMUA LULUS" (exit 0) atau "ADA YANG GAGAL" (exit 1).
set -u
cd "$(dirname "$0")/.."
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
FAIL=0

mkdir -p "$T/out"
javac -encoding UTF-8 -Xlint:all -d "$T/out" app/src/main/java/dev/litepresence/core/*.java tools/jvmtest/*.java || exit 1
JAVA="java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp $T/out"

echo "== MiniJson: uji diferensial (dokumen acak, dibaca utuh / 1 byte / 7 byte / 4093 byte; READY 8 MB di heap 64 MB)"
python3 -I tools/jvmtest/gen_cases.py "$T/cases" >/dev/null || exit 1
if $JAVA -Xmx64m JsonTest "$T/cases" | tail -n 12 | tee "$T/json.log" | grep -q "gagal=0"; then
  tail -n 1 "$T/json.log"
else
  cat "$T/json.log"; FAIL=1
fi

run_gw() {
  local mode=$1 port=$2
  python3 -I tools/jvmtest/mock_gw.py "$mode" "$port" >"$T/py_$mode.log" 2>&1 &
  local pp=$!
  sleep 0.8
  timeout 90 $JAVA GatewayTest "$mode" "$port" >"$T/java_$mode.log" 2>&1
  local jr=$?
  wait $pp
  local pr=$?
  if [ $jr -eq 0 ] && [ $pr -eq 0 ] && grep -q "PASS $mode" "$T/py_$mode.log"; then
    echo "Gateway skenario $mode: LULUS"
  else
    echo "Gateway skenario $mode: GAGAL (java=$jr python=$pr)"
    tail -n 25 "$T/py_$mode.log" "$T/java_$mode.log"
    FAIL=1
  fi
}
echo "== Gateway: A = READY 3 MB terfragmentasi + resume/identify ulang + close 4004; B = deteksi zombie; C = penggabungan presence + close 1000"
run_gw A 18765
run_gw B 18766
run_gw C 18767

if [ $FAIL -eq 0 ]; then echo "SEMUA LULUS"; else echo "ADA YANG GAGAL"; exit 1; fi
