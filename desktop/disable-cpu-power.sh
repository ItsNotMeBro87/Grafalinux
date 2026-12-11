#!/bin/sh
# Undo enable-cpu-power.sh: the CPU power counter becomes root-only again.
RULE=/etc/udev/rules.d/90-grafalinux-rapl.rules
sudo rm -f "$RULE"
sudo udevadm control --reload >/dev/null 2>&1 || true
for f in /sys/class/powercap/intel-rapl:*/energy_uj; do
  [ -e "$f" ] && sudo chmod 0400 "$f"
done
echo "Done. The counter is root-only again."
