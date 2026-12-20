#!/bin/sh
# Build HealthReminder.jar. Put bat_interfaces.jar in this folder first.
[ -f bat_interfaces.jar ] || { echo "Missing bat_interfaces.jar"; exit 1; }
rm -rf buildhr && mkdir buildhr
javac --release 8 -cp bat_interfaces.jar -d buildhr HealthReminder.java || exit 1
jar cf HealthReminder.jar -C buildhr .
echo "Built HealthReminder.jar - copy it to the batclient/plugins folder and restart the client."
