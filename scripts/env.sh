# source this: puts the bundled adb on PATH
export FS_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]:-$0}")/.." && pwd)"
export PATH="$FS_ROOT/tools/platform-tools:$PATH"
export JAVA_HOME="$FS_ROOT/tools/jdk"
export ANDROID_HOME="$FS_ROOT/tools/android-sdk"
export PATH="$JAVA_HOME/bin:$FS_ROOT/tools/gradle/bin:$PATH"
