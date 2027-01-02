set -eu
cd "$(dirname "$0")"
. ./env
classes=$(mktemp -d ".classes.XXXXXXXX")
trap 'python -c "import shutil,sys; shutil.rmtree(sys.argv[1])" "$classes"' EXIT
clang -O2 -fPIC -I"${LITERT_INCLUDE:-../llm/fast/include}" -c bridge.c -o bridge.o
python - <<'PY'
import shlex,subprocess
s=subprocess.check_output('clang -### -shared bridge.o -Llib/arm64-v8a -llitert-lm -Wl,-z,defs -o lib/arm64-v8a/libbridge.so'.split(),stderr=subprocess.STDOUT).decode()
subprocess.check_call([i for i in shlex.split(s.splitlines()[-1]) if not i.startswith('-rpath')])
PY
javac -encoding UTF-8 --release 8 -classpath sdk/android.jar -d "$classes" ./*.java
java -cp "$D/share/java/d8.jar" com.android.tools.r8.D8 --min-api 31 --lib sdk/android.jar --output . "$classes"/kr/local/gemma/*.class
aapt package -f -M AndroidManifest.xml -I sdk/android.jar -A assets -F base.apk
aapt add base.apk classes.dex lib/arm64-v8a/libbridge.so lib/arm64-v8a/liblitert-lm.so
zipalign -f 4 base.apk aligned.apk
java -jar "$D/share/java/apksigner.jar" sign --ks local.p12 --ks-pass file:signing.pass --out GemmaLocal.apk aligned.apk
java -jar "$D/share/java/apksigner.jar" verify --verbose GemmaLocal.apk
