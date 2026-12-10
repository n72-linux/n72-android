#!/system/bin/sh
# Initialize N72-CS42L58 ALSA mixer defaults for Android playback & capture
/system/bin/alsa_amixer -c 0 sset 'Headphone' 66 on >/dev/null 2>&1
/system/bin/alsa_amixer -c 0 sset 'Speaker Amp' 26 on >/dev/null 2>&1
/system/bin/alsa_amixer -c 0 sset 'Capture' 32 on >/dev/null 2>&1
exit 0
