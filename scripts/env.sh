# Source this file to use vloc from a checkout without installing the package.
export VLOC_HOME="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export PYTHONPATH="$VLOC_HOME/src:${PYTHONPATH:-}"
