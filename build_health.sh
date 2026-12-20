#!/bin/sh
# Build HealthReminder.jar with healthreminder.png bundled inside.
# Put bat_interfaces.jar and healthreminder.png in this folder first.
[ -f bat_interfaces.jar ] || { echo "Missing bat_interfaces.jar"; exit 1; }
[ -f healthreminder.png ] || { echo "Missing healthreminder.png"; exit 1; }
rm -rf buildhr && mkdir buildhr
javac --release 8 -cp bat_interfaces.jar -d buildhr HealthReminder.java || exit 1
cp healthreminder.png buildhr/
jar cf HealthReminder.jar -C buildhr .
echo "Built HealthReminder.jar - copy it to the batclient/plugins folder and restart the client."
