"""Container health probe that reads the health listener from shared config."""

from __future__ import annotations

import sys
from urllib.error import HTTPError, URLError
from urllib.request import urlopen

from app.config import ConfigError, load_settings
from app.util.address import format_http_url, split_host_port


def main() -> int:
    try:
        settings = load_settings()
        endpoint = split_host_port(settings.ai_service.health_addr)
        url = format_http_url(endpoint.host, endpoint.port, path="/health/ready")
        with urlopen(url, timeout=3) as response:
            if response.status != 200:
                print(f"health check failed: HTTP {response.status}")
                return 1
    except (ConfigError, HTTPError, URLError, OSError, ValueError) as exc:
        print(f"health check failed: {exc}", file=sys.stderr)
        return 1

    print("ready")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
