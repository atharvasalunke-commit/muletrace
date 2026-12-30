from pathlib import Path
import sys

# Ensure `ml-service/` is importable whether pytest runs from here or repo root.
ML_SERVICE_DIR = Path(__file__).resolve().parent.parent
if str(ML_SERVICE_DIR) not in sys.path:
    sys.path.insert(0, str(ML_SERVICE_DIR))
