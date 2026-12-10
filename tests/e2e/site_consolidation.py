"""Exercise canonical Home in the release GUI gate using a disposable predecessor-shaped database."""
from pathlib import Path
import sys
from canonical_home import run

if __name__ == "__main__":
    apk = str(Path(sys.argv[1]).resolve())
    run(apk, apk)
