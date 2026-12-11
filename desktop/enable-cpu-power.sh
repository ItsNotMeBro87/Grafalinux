#!/bin/sh
# Optional, one-time: lets normal programs (like Grafalinux) read the CPU power counter (RAPL).
# Linux hides this counter from non-root users since kernel 5.10, because very precise power readings
# can in theory be abused to guess secrets (the "PLATYPUS" research). On a personal PC that only you use,
# making it readable is generally considered acceptable. Undo it any time with disable-cpu-power.sh.
set -e
RULE=/etc/udev/rules.d/90-grafalinux-rapl.rules
echo "This will (using sudo):"
echo "  1. create $RULE so the counter is readable after every boot"
echo "  2. make the counter readable right now"
echo
printf "Continue? [y/N] "
read ans
[ "$ans" = "y" ] || [ "$ans" = "Y" ] || { echo "Nothing changed."; exit 0; }

sudo tee "$RULE" >/dev/null <<'RULE_EOF'
# Grafalinux: allow reading the CPU package energy counter (undo: delete this file)
SUBSYSTEM=="powercap", ACTION=="add|change", RUN+="/bin/sh -c 'chmod a+r /sys%p/energy_uj'"
RULE_EOF
sudo udevadm control --reload >/dev/null 2>&1 || true
sudo udevadm trigger --subsystem-match=powercap --action=add >/dev/null 2>&1 || true
for f in /sys/class/powercap/intel-rapl:*/energy_uj; do
  [ -e "$f" ] && sudo chmod a+r "$f"
done

if cat /sys/class/powercap/intel-rapl:0/energy_uj >/dev/null 2>&1; then
  echo "Done. Restart the Grafalinux server (Stop, then Start on its settings page)."
else
  echo "The counter is still not readable. Please tell the developer which CPU you have."
fi
