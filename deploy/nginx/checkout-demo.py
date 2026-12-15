#!/usr/bin/env python3
"""Exercise checkout stock and Redis limits through two app processes and Nginx."""

from argparse import ArgumentParser
from concurrent.futures import ThreadPoolExecutor
from contextlib import ExitStack
from http.cookiejar import CookieJar
from pathlib import Path
from threading import Barrier
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import HTTPCookieProcessor, Request, build_opener, urlopen
import json
import os
import secrets
import shutil
import signal
import socket
import subprocess
import tempfile
import time
import uuid
import sys


ROOT = Path(__file__).resolve().parents[2]
BACKEND = ROOT / "backend"
ORIGIN = "http://127.0.0.1:8090"
DB = "marketplace_test"
PORTS = (8091, 8092)
REDIS_PORT = 16379
RATE_LIMIT = 5
RATE_WINDOW = 10


def sql(statement, tag=""):
    """Runs SQL against the fixed local test database without prompting for credentials."""
    return subprocess.run(
        ["psql", "-XqwAt", "-h", "127.0.0.1", "-p", "5432", "-U", DB, "-d", DB,
         "-v", "ON_ERROR_STOP=1", "-v", f"tag={tag}"],
        input=statement, text=True, stdout=subprocess.PIPE, check=True,
    ).stdout.strip()


def seed(tag):
    """Adds a uniquely named product with one remaining unit in the test database."""
    return int(sql(r"""
        BEGIN;
        INSERT INTO categories (name) VALUES (:'tag') RETURNING id AS parent_id \gset
        INSERT INTO categories (name, parent_id) VALUES (:'tag' || '-produce', :parent_id)
            RETURNING id AS category_id \gset
        INSERT INTO products (category_id, name, status) VALUES (:category_id, :'tag', 'PUBLISHED')
            RETURNING id AS product_id \gset
        INSERT INTO product_skus (product_id, code, specifications, price, available_stock)
            VALUES (:product_id, :'tag', '{"packSize":"1 kg"}', 3.49, 1) RETURNING id;
        COMMIT;
    """, tag))


def clean(tag, with_catalog):
    """Removes only the shoppers and optional catalog fixture created by this run."""
    catalog = r"""
        SELECT id AS product_id FROM products WHERE name = :'tag' AND category_id IN (
            SELECT id FROM categories WHERE name = :'tag' || '-produce'
        ) \gset
        DELETE FROM product_skus WHERE code = :'tag';
        DELETE FROM products WHERE id = :product_id;
        DELETE FROM catalog_search_updates WHERE product_id = :product_id;
        DELETE FROM categories WHERE name = :'tag' || '-produce';
        DELETE FROM categories WHERE name = :'tag';
    """
    sql("""
        BEGIN;
        DELETE FROM order_stock_reservations WHERE order_id IN (
            SELECT o.id FROM customer_orders o JOIN customers c ON c.id = o.customer_id
            WHERE c.email IN (:'tag' || '-1@example.test', :'tag' || '-2@example.test')
        );
        DELETE FROM customer_orders WHERE customer_id IN (
            SELECT id FROM customers WHERE email IN (:'tag' || '-1@example.test', :'tag' || '-2@example.test')
        );
        DELETE FROM spring_session WHERE principal_name IN (:'tag' || '-1@example.test', :'tag' || '-2@example.test');
        DELETE FROM customers WHERE email IN (:'tag' || '-1@example.test', :'tag' || '-2@example.test');
    """ + (catalog if with_catalog else "") + "COMMIT;", tag)


class Shopper:
    """Uses the storefront API with this shopper's real session and CSRF token."""

    def __init__(self, email, sku=None):
        """Registers, signs in, and adds the stock fixture when one is supplied."""
        self.http = build_opener(HTTPCookieProcessor(CookieJar()))
        credentials = {"email": email, "password": secrets.token_urlsafe(24)}
        assert self.post("/register", credentials)[0] == 201
        assert self.post("/session/login", credentials, form=True)[0] == 204
        if sku is not None:
            assert self.post(f"/cart/{sku}", {"quantity": 1})[0] == 200

    def get(self, path):
        """Reads an owned resource using the shopper's session."""
        with self.http.open(f"{ORIGIN}/api/customer{path}", timeout=10) as response:
            return json.load(response)

    def post(self, path, payload, form=False, start=None, csrf=None):
        """Uses a session CSRF token and returns the status, body, and response headers."""
        if csrf is None:
            csrf = self.get("/session/csrf")
        if form:
            body = urlencode(payload)
            media_type = "application/x-www-form-urlencoded"
        else:
            body = json.dumps(payload)
            media_type = "application/json"
        req = Request(f"{ORIGIN}/api/customer{path}", data=body.encode(), headers={
            "Content-Type": media_type, csrf["headerName"]: csrf["token"],
        })
        if start is not None:
            start.wait(timeout=10)
        try:
            with self.http.open(req, timeout=15) as response:
                body = None if response.status == 204 else json.load(response)
                return response.status, body, response.headers
        except HTTPError as failure:
            with failure:
                return failure.code, json.load(failure), failure.headers

    def checkout(self, start=None, csrf=None):
        """Submits a distinct checkout attempt, optionally after a shared barrier."""
        version = self.get("/cart")["checkoutVersion"]
        return self.post("/orders", {"requestKey": str(uuid.uuid4()), "checkoutVersion": version}, start=start, csrf=csrf)


def stop(process):
    """Stops a process owned by this script, with a bounded wait."""
    if process.poll() is not None:
        return
    process.terminate()
    try:
        process.wait(timeout=8)
    except subprocess.TimeoutExpired:
        process.kill()
        process.wait()


def start_process(stack, run_dir, label, args, cwd=ROOT):
    """Captures a service's logs and guarantees shutdown when the demo exits."""
    log = stack.enter_context((run_dir / f"{label}.log").open("w"))
    process = subprocess.Popen(args, cwd=cwd, stdout=log, stderr=subprocess.STDOUT)
    stack.callback(stop, process)
    return process


def wait_backend(port, process):
    """Waits for a public API response after Spring Boot and Flyway finish startup."""
    for _ in range(90):
        if process.poll() is not None:
            raise RuntimeError(f"Backend on {port} exited during startup")
        try:
            with urlopen(f"http://127.0.0.1:{port}/api/flash-deals", timeout=0.5):
                return
        except (URLError, TimeoutError):
            time.sleep(0.5)
    raise RuntimeError(f"Backend on {port} did not become ready")


def checkout_traffic(run_dir):
    """Reads only checkout POST results and their observed upstreams from Nginx."""
    traffic = [line.split() for line in (run_dir / "checkout-access.log").read_text().splitlines()
               if line.startswith("POST /api/customer/orders ")]
    return [{"status": int(row[2]), "upstream": row[3]} for row in traffic]


def verify_stock(tag, sku, run_dir):
    """Asserts split routing, one successful stock hold, and the losing shopper's cart."""
    shoppers = [Shopper(f"{tag}-{n}@example.test", sku) for n in (1, 2)]
    start = Barrier(2)
    with ThreadPoolExecutor(max_workers=2) as pool:
        results = list(pool.map(lambda shopper: shopper.checkout(start), shoppers))
    assert sorted(status for status, _, _ in results) == [200, 409], results
    winner = next(body for status, body, _ in results if status == 200)
    assert winner["summary"]["status"] == "PENDING_PAYMENT", winner
    loser = next(index for index, (status, _, _) in enumerate(results) if status == 409)
    conflict = results[loser][1]
    assert conflict["code"] == "STOCK_CHANGED" and conflict["items"][0]["skuId"] == sku, conflict
    assert any(line["skuId"] == sku and line["quantity"] == 1
               for line in shoppers[loser].get("/cart")["items"])
    stock, orders, holds = sql("""
        SELECT s.available_stock,
               (SELECT count(*) FROM customer_order_lines WHERE sku_id = s.id),
               (SELECT coalesce(sum(quantity), 0) FROM order_stock_reservations WHERE sku_id = s.id)
        FROM product_skus s WHERE s.code = :'tag';
    """, tag).split("|")
    assert (stock, orders, holds) == ("0", "1", "1"), (stock, orders, holds)
    traffic = checkout_traffic(run_dir)
    assert len(traffic) == 2, traffic
    assert {row["status"] for row in traffic} == {200, 409}, traffic
    assert {row["upstream"] for row in traffic} == {f"127.0.0.1:{port}" for port in PORTS}, traffic
    return {
        "requests": traffic,
        "skuId": sku,
        "availableStock": int(stock),
        "orderCount": int(orders),
        "reservedUnits": int(holds),
        "losingCartRetained": True,
    }


def verify_rate_limit(tag, run_dir):
    """Proves one account exhausts a shared Redis quota and recovers after its expiry."""
    shopper = Shopper(f"{tag}-1@example.test")
    # Fetch once so alternating CSRF GETs cannot route every POST to the same backend.
    csrf = shopper.get("/session/csrf")
    burst = [shopper.checkout(csrf=csrf) for _ in range(RATE_LIMIT + 1)]
    expected = [409] * RATE_LIMIT + [429]
    assert [status for status, _, _ in burst] == expected, burst
    retry_after = int(burst[-1][2]["Retry-After"])
    assert 0 < retry_after <= RATE_WINDOW, retry_after
    time.sleep(retry_after + 0.1)
    recovered, _, headers = shopper.checkout(csrf=csrf)
    assert recovered == 409 and "Retry-After" not in headers, recovered
    traffic = checkout_traffic(run_dir)
    assert [row["status"] for row in traffic] == [*expected, 409], traffic
    assert {row["upstream"] for row in traffic[:-1]} == {f"127.0.0.1:{port}" for port in PORTS}, traffic
    orders = int(sql("""
        SELECT count(*) FROM customer_orders o JOIN customers c ON c.id = o.customer_id
        WHERE c.email = :'tag' || '-1@example.test';
    """, tag))
    assert orders == 0, orders
    return {"requests": traffic, "retryAfterSeconds": retry_after, "orderCount": orders}


def main():
    """Starts an isolated demo, checks the invariant, and removes its fixtures."""
    parser = ArgumentParser()
    parser.add_argument("scenario", choices=("checkout", "rate-limit"), default="checkout", nargs="?")
    stock_test = parser.parse_args().scenario == "checkout"
    if sql("SELECT current_database(), current_user;") != f"{DB}|{DB}":
        raise RuntimeError("The test database and role must both be marketplace_test")
    for port in (8090, *PORTS, REDIS_PORT):
        with socket.socket() as check:
            # A previous demo can leave local TCP connections in TIME_WAIT after its listener closes.
            check.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            check.bind(("127.0.0.1", port))
    jar = BACKEND / "target" / "marketplace-backend-0.0.1-SNAPSHOT.jar"
    if not jar.is_file():
        raise FileNotFoundError("Build the backend jar before running the demo")
    bundled_nginx = ROOT / "deploy/nginx/run/bin/nginx"
    nginx = os.environ.get("MARKETPLACE_NGINX_BIN") or (
        str(bundled_nginx) if bundled_nginx.is_file() else shutil.which("nginx")
    )
    if not nginx:
        raise FileNotFoundError("Install Nginx or set MARKETPLACE_NGINX_BIN")
    run_dir = Path(tempfile.mkdtemp(prefix="marketplace-checkout-demo-"))
    print(f"Demo logs: {run_dir}", flush=True)
    tag = f"checkout-demo-{uuid.uuid4().hex[:12]}"
    fixtures_started = False
    try:
        with ExitStack() as stack:
            start_process(stack, run_dir, "redis", ["redis-server", "--bind", "127.0.0.1",
                          "--port", str(REDIS_PORT), "--save", "", "--appendonly", "no"], cwd=run_dir)
            apps = [start_process(stack, run_dir, f"backend-{port}", ["java", "-Xmx384m", "-jar", str(jar),
                    "--spring.profiles.active=dev", "--server.address=127.0.0.1", f"--server.port={port}",
                    f"--spring.datasource.url=jdbc:postgresql://127.0.0.1:5432/{DB}",
                    f"--spring.datasource.username={DB}", "--spring.datasource.password=${local.test.password:}",
                    f"--spring.data.redis.url=redis://127.0.0.1:{REDIS_PORT}",
                    f"--marketplace.checkout.rate-limit.max-requests={RATE_LIMIT}",
                    f"--marketplace.checkout.rate-limit.window-seconds={RATE_WINDOW}",
                    "--marketplace.search.sync-enabled=false", "--marketplace.checkout.rabbitmq.enabled=false",
                    "--marketplace.mail.enabled=false", "--marketplace.test-page.enabled=false"],
                    cwd=BACKEND) for port in PORTS]
            for port, app in zip(PORTS, apps):
                wait_backend(port, app)
            proxy = start_process(stack, run_dir, "nginx", [nginx, "-e", "stderr", "-p", f"{run_dir}/",
                                  "-c", str(ROOT / "deploy/nginx/checkout-demo.conf"), "-g", "daemon off;"])
            wait_backend(8090, proxy)
            sku = seed(tag) if stock_test else None
            fixtures_started = True
            report = verify_stock(tag, sku, run_dir) if stock_test else verify_rate_limit(tag, run_dir)
    finally:
        if fixtures_started:
            clean(tag, stock_test)
    print(json.dumps(report))


def terminate(_signal, _frame):
    """Allows a stopped runner to close its child processes and clean up test records."""
    sys.exit("Checkout demo was stopped")


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, terminate)
    main()
