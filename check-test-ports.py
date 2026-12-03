#!/usr/bin/env python3
"""Проверяет RCON- и игровой TCP-порты до подготовки тестового сервера (нужен lsof)."""

import argparse
import subprocess


def port(value):
    try:
        number = int(value)
    except ValueError:
        raise argparse.ArgumentTypeError('порт должен быть целым числом') from None
    if not 1 <= number <= 65535:
        raise argparse.ArgumentTypeError('порт должен быть от 1 до 65535')
    return number


parser = argparse.ArgumentParser(description=__doc__, add_help=False)
parser.add_argument('-h', '--help', action='help', help='показать справку и выйти')
parser.add_argument('rcon_port', type=port, help='TCP-порт RCON')
parser.add_argument('server_port', type=port, help='игровой TCP-порт')
args = parser.parse_args()
if args.rcon_port == args.server_port:
    parser.error('RCON_PORT и SERVER_PORT должны различаться')

# lsof видит IPv4/IPv6 и все локальные адреса, не путая LISTEN с TIME_WAIT.
# Проверка не резервирует порты на время последующей сборки и запуска JVM.
for number in (args.rcon_port, args.server_port):
    try:
        result = subprocess.run(
            ['lsof', '-nP', '-a', f'-iTCP:{number}', '-sTCP:LISTEN'],
            stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, text=True, check=False
        )
    except FileNotFoundError:
        raise SystemExit('Для проверки портов нужен lsof; установите его перед запуском сервера.') from None
    if result.returncode == 0:
        raise SystemExit(
            f'Порт {number} занят; остановите другой сервер или задайте RCON_PORT/SERVER_PORT.'
        )
    if result.returncode != 1 or result.stderr.strip():
        raise SystemExit(f'Не удалось проверить порт {number}: {result.stderr.strip() or result.returncode}')
