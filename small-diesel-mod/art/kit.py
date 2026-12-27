"""Совместимость с запуском python3 art/*.py из клона tfc-addons."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'art-common'))
from art_common import assets as assets, png as png
from art_common.kit import *  # noqa: F403
