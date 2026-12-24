# Sets JAVA_HOME to a JDK 21, for the Gradle runs of the macOS app. Source it.
# A JAVA_HOME that is already set wins. Otherwise it is macOS's registered JDK 21, or Homebrew's
# openjdk@21, which macOS does not know about.
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/java" ]; then
    for candidate in \
        "$(/usr/libexec/java_home -F -v 21 2>/dev/null || true)" \
        /opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home; do
        if [ -x "$candidate/bin/java" ] && "$candidate/bin/java" -version 2>&1 | grep -q 'version "21'; then
            export JAVA_HOME="$candidate"
            break
        fi
    done
fi
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/java" ]; then
    echo "error: JDK 21 not found. Install one, or set JAVA_HOME." >&2
    exit 1
fi
