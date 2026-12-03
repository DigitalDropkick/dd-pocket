#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
(cd lora/baselines/v0.2 && sha256sum -c SHA256SUMS)
PYTHONDONTWRITEBYTECODE=1 python3 tests/field_lora.py

python3 tests/rf_native.py
