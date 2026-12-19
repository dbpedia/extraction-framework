#!/bin/sh
set -eu

file=uris.lst
while getopts f: flag; do
    case "$flag" in
        f) file=$OPTARG ;;
        *) exit 1 ;;
    esac
done

./createMinidump.sh -f "$file"
printf '%s\n' "$file" > minidump_file_used.txt
