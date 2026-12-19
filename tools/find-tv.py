#!/usr/bin/env python3
"""EN: Find Android TVs on the local network: scans this computer's /24 subnet for ADB (port 5555)
    and Google Cast (port 8008) and prints the TV= value for the other scripts. Saves nothing.
PL: Szuka telewizorów z Android TV w sieci lokalnej: skanuje podsieć /24 tego komputera w poszukiwaniu
    ADB (port 5555) i Google Cast (port 8008) i wypisuje wartość TV= dla pozostałych skryptów. Niczego nie zapisuje.

Usage / Użycie:
    python tools/find-tv.py                    # EN: scan / PL: skanuj
    python tools/find-tv.py --subnet 192.0.2   # EN: other subnet (VPN, several adapters) / PL: inna podsieć
Exit code / kod wyjścia: 0 = ADB found / znaleziono ADB, 1 = not found / nie znaleziono.
"""
import argparse
import ipaddress
import json
import socket
import sys
import urllib.request
from concurrent.futures import ThreadPoolExecutor

ADB_PORT, CAST_PORT = 5555, 8008


def local_ipv4():
    # EN: The address the system would use to reach the internet; a UDP connect sends no packets.
    # PL: Adres, którego system użyłby do wyjścia do internetu; connect po UDP nie wysyła pakietów.
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        try:
            s.connect(("192.0.2.1", 9))
            return s.getsockname()[0]
        except OSError:
            return None


def is_open(host, port, timeout):
    try:
        with socket.create_connection((host, port), timeout=timeout):
            return True
    except OSError:
        return False


def cast_name(host):
    try:
        url = f"http://{host}:{CAST_PORT}/setup/eureka_info?params=name"
        with urllib.request.urlopen(url, timeout=3) as r:
            return json.load(r).get("name", "")
    except (OSError, ValueError):
        return ""


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--subnet", help="first three octets, e.g. 192.0.2 / pierwsze trzy liczby adresu")
    ap.add_argument("--timeout", type=float, default=1.0, help="seconds per port / sekundy na port")
    args = ap.parse_args()

    if args.subnet:
        subnet = args.subnet.rstrip(".")
    else:
        ip = local_ipv4()
        if not ip:
            sys.exit("FAILED: cannot find this computer's IP; use --subnet / nie znam IP komputera; użyj --subnet")
        subnet = ip.rsplit(".", 1)[0]
    try:
        ipaddress.ip_network(f"{subnet}.0/24")
    except ValueError:
        sys.exit(f"FAILED: bad subnet / zła podsieć: {subnet}")

    print(f"Scanning / skanuję {subnet}.0/24 …", flush=True)
    targets = [(f"{subnet}.{i}", p) for i in range(1, 255) for p in (ADB_PORT, CAST_PORT)]
    with ThreadPoolExecutor(max_workers=128) as pool:
        results = list(pool.map(lambda t: (t, is_open(t[0], t[1], args.timeout)), targets))
    open_ = [t for t, ok in results if ok]
    adb = [h for h, p in open_ if p == ADB_PORT]
    cast = [h for h, p in open_ if p == CAST_PORT]

    for h in cast:
        name = cast_name(h)
        print(f"  Cast: {h}" + (f" ({name})" if name else ""))
    if not adb:
        print("No device with ADB open. On the TV: Developer options -> network (USB) debugging.")
        print("Brak urządzenia z otwartym ADB. Na telewizorze: Opcje programisty -> debugowanie sieciowe (USB).")
        if cast:
            print("(Your TV is probably one of the Cast devices above. / Telewizor to pewnie jedno z urządzeń Cast.)")
        return 1
    for h in adb:
        print(f"  ADB: {h}")
    print("Next / dalej:")
    print(f"  export TV={adb[0]}:{ADB_PORT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
