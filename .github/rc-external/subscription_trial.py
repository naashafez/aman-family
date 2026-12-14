"""Read a completed Stripe sandbox checkout and its associated subscription; no billing mutations."""
import argparse, os, sys, json
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from aman.provider_lifecycle import checkout_subscription
p=argparse.ArgumentParser();p.add_argument('--query-test',action='store_true');a=p.parse_args()
if not a.query_test:
    print('No network request made. Use private sandbox credentials only.');sys.exit(0)
try:
    import httpx
    with httpx.Client(timeout=12,follow_redirects=False,trust_env=False) as client:
        result=checkout_subscription(client,os.environ['AMAN_STRIPE_TEST_KEY'],os.environ['AMAN_STRIPE_TEST_CHECKOUT'],os.environ['AMAN_STRIPE_TEST_PRICE'])
    print(json.dumps(result))
except Exception:
    print('Sandbox verification failed. No entitlement or payment changed.',file=sys.stderr);sys.exit(1)
