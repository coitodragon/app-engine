#!/bin/bash
# usage: javacheck.sh <tree-dir> <package>  — compiles app Java against Android stubs + a generated R class
set -e
T=$1; P=$2; W=$(mktemp -d)
mkdir -p $W/r/${P//.//}
cat > $W/r/${P//.//}/R.java <<R
package $P;
public final class R { public static final class string { public static final int gh_repo=1, apk_name=2, channel=3, app_name=4; }
public static final class color { public static final int bar_color=1, icon_bg=2; } public static final class bool { public static final int updates_enabled=1; } public static final class drawable { public static final int ic_stat=1, ic_fg=2, ic_launcher=3; } }
R
javac -nowarn -Xlint:none -d $W/out -sourcepath $(dirname "$0")/stubs $(find $(dirname "$0")/stubs -name '*.java') $W/r/${P//.//}/R.java $(find $T/app/src/main/java -name '*.java') > $W/log 2>&1 || true
grep -v '^Note:\|^Picked up' $W/log || true
if grep -q 'error' $W/log; then echo "JAVA FAIL $P"; exit 1; fi; echo "JAVA OK $P"
