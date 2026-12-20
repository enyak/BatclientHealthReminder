@echo off
rem Build HealthReminder.jar with healthreminder.png bundled inside.
rem Put bat_interfaces.jar and healthreminder.png in this folder first.
if not exist bat_interfaces.jar (echo Missing bat_interfaces.jar & exit /b 1)
if not exist healthreminder.png (echo Missing healthreminder.png & exit /b 1)
if exist buildhr rmdir /s /q buildhr
mkdir buildhr
javac --release 8 -cp bat_interfaces.jar -d buildhr HealthReminder.java || exit /b 1
copy healthreminder.png buildhr\\ >nul
jar cf HealthReminder.jar -C buildhr .
echo Built HealthReminder.jar - copy it to the batclient\\plugins folder and restart the client.
