"""Command line entry point: ``python -m vloc <command>``."""

from __future__ import annotations

import argparse

from ..logging_utils import setup_logging
from . import build_map, inspect_map, localize, visualize


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="vloc",
        description="Visual localization: offline mapping and online relocalization.",
    )
    sub = parser.add_subparsers(dest="command", required=True)
    build_map.add_parser(sub)
    localize.add_parser(sub)
    inspect_map.add_parser(sub)
    visualize.add_parser(sub)
    return parser


def main(argv: list[str] | None = None) -> int:
    setup_logging()
    parser = build_parser()
    args = parser.parse_args(argv)
    return int(args.func(args) or 0)
