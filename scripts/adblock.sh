#!/usr/bin/env bash
# System-wide DNS ad blocking via Android "Private DNS" (DNS-over-TLS).
# Fire OS hides this setting in its menus, but the underlying Android 9 setting works over adb.
#   scripts/adblock.sh on [hostname]   default: dns.adguard-dns.com
#   scripts/adblock.sh off
#   scripts/adblock.sh status
# Other hostnames: <id>.dns.nextdns.io (customisable lists), family.adguard-dns.com, or your own AdGuard Home/Pi-hole with DoT.
source "$(dirname "$0")/env.sh"
case "${1:-status}" in
  on)
    host="${2:-dns.adguard-dns.com}"
    adb shell settings put global private_dns_mode hostname
    adb shell settings put global private_dns_specifier "$host"
    # Also opt out of Amazon interest-based ads / data collection where exposed
    adb shell settings put secure limit_ad_tracking 1 2>/dev/null
    echo "Private DNS -> $host" ;;
  off)
    adb shell settings put global private_dns_mode off
    adb shell settings delete global private_dns_specifier
    echo "Private DNS disabled" ;;
  status)
    echo "mode:      $(adb shell settings get global private_dns_mode)"
    echo "specifier: $(adb shell settings get global private_dns_specifier)"
    echo "Test: open a browser on the TV to https://d3ward.github.io/toolz/adblock" ;;
esac
