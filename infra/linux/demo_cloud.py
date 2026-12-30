#!/usr/bin/env python3
"""Install the repository's synthetic course catalog after manage.py init/start.

Only for an isolated TEST installation. Never imports a live seed, creates an
order, runs a payment or resets inventory. Re-run to repair image/search delivery.
"""
import argparse
import base64
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
from urllib.parse import quote

sys.dont_write_bytecode = True
from manage import ROOT, read_settings

TEMPLATE = ROOT / "database/seed/morrow-demo.sql.template"
DIST = ROOT / "frontend/morrow-consumer/dist"
SECONDARY = (("9910000000113", "9910000000114"), ("9910000000115", "9910000000116"),
             ("9910000000117", "9910000000118"))


class Failure(Exception):
    """Only sanitized messages should be passed to this exception."""


def require(ok, reason):
    if not ok:
        raise Failure(reason)


def settings(env, runtime):
    env, runtime = env.resolve(strict=True), runtime.resolve(strict=True)
    require(sys.platform == "linux" and
            runtime.is_relative_to("/srv/morrow") and runtime != Path("/srv/morrow") and
            not runtime.is_relative_to(ROOT) and not runtime.stat().st_mode & 0o077 and
            (env.is_relative_to("/etc/morrow") or env.is_relative_to(runtime)) and
            not env.stat().st_mode & 0o077, "Expected private Linux deployment settings")
    cfg = read_settings(env, allow_identical=True)
    project = cfg["MORROW_COMPOSE_PROJECT"]
    deployed = json.loads((runtime / "compose.resolved.json").read_text(encoding="utf-8"))
    require(re.fullmatch(r"morrow-[a-z0-9-]+", project) and deployed["name"] == project
            and cfg["MORROW_RUNTIME_DIR"] == str(runtime), "Deployment project/runtime mismatch")
    return cfg


def fixtures(cfg):
    require(cfg.get("MORROW_PAYMENT_ADAPTER") == "test", "Requires MORROW_PAYMENT_ADAPTER=test")
    # Only the real release's reserved synthetic IDs are eligible for seeding.
    defaults = read_settings(ROOT / ".env.example", allow_identical=True)
    values = {}
    for token in set(re.findall(r"__([A-Z0-9_]+?)__", TEMPLATE.read_text(encoding="utf-8"))):
        if token.endswith("_BCRYPT"):
            continue
        key = token if token.startswith("MORROW_") else "MORROW_" + token
        value = cfg[key]
        if token.endswith("_USERNAME"):
            valid = re.fullmatch(r"(?![0-9]+$)[A-Za-z0-9_]{4,16}", value)
        elif token.endswith("_PHONE"):
            valid = re.fullmatch(r"199000000[0-9]{2}", value)
        else:
            valid = re.fullmatch(r"[1-9][0-9]{0,17}", value) and value == defaults[key]
        require(valid, "Invalid synthetic setting " + key)
        values[token] = value
    require(values["DEMO_PHONE"] != values["TEST_PHONE"] and
            values["DEMO_SHOP_USERNAME"].lower() != values["TEST_SHOP_USERNAME"].lower(),
            "Synthetic principals must be distinct")
    return values


def render(cfg, values, image):
    import bcrypt
    replacements = dict(values)
    for who in ("DEMO", "TEST", "DEMO_SHOP", "TEST_SHOP", "PLATFORM"):
        password = cfg["MORROW_" + who + "_PASSWORD"]
        if who in ("DEMO", "TEST"):
            classes = sum(bool(re.search(pattern, password))
                          for pattern in ("[A-Z]", "[a-z]", "[0-9]", "[^A-Za-z0-9]"))
            valid = 6 <= len(password) <= 20 and classes >= 2 and password != values[who + "_PHONE"]
            who += "_CONSUMER"
        elif who.endswith("_SHOP"):
            valid = re.fullmatch(r"(?![0-9]+$)[A-Za-z0-9_]{4,16}", password)
        else:
            valid = 6 <= len(password) <= 16
        require(valid, "Invalid synthetic password policy for " + who)
        replacements[who + "_BCRYPT"] = bcrypt.hashpw(password.encode(), bcrypt.gensalt(10)).decode()
    sql = TEMPLATE.read_text(encoding="utf-8-sig")
    sql = re.sub(r"__([A-Z0-9_]+?)__", lambda match: replacements[match[1]], sql)
    sql = re.sub(r"https://images\.unsplash\.com/[^']+", lambda _: image, sql)
    require("__" not in sql and "unsplash.com" not in sql and image in sql, "Unexpected demo template")
    return sql


def docker(*args, data=None, env=None):
    process = subprocess.run(["docker", *args], input=data, env=env, capture_output=True, timeout=90)
    if process.returncode:
        # MySQL/MinIO may echo SQL, credential hashes or connection information.
        code = re.search(rb"ERROR [0-9]+ \([A-Z0-9]+\) at line [0-9]+", process.stderr)
        raise Failure("Docker operation failed" + (": " + code[0].decode() if code else ""))
    return process.stdout.decode().strip()


def owned(project, service):
    ids = docker("ps", "--filter", "label=com.docker.compose.project=" + project,
                 "--filter", "label=com.docker.compose.service=" + service, "--format", "{{.ID}}").split()
    require(len(ids) == 1, "Expected one running " + service + " container")
    return ids[0]


def request(port, path, method="GET", headers=None, body=None):
    # Never forward internal headers to an HTTP proxy or a redirect target.
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=15)
    try:
        conn.request(method, path, body=body, headers=headers or {})
        response = conn.getresponse()
        data = response.read(4 * 1024 * 1024 + 1)
        require(len(data) <= 4 * 1024 * 1024, "Oversized local response")
        return response.status, data
    finally:
        conn.close()


def publish(cfg, container, source):
    bucket = cfg.get("MINIO_PUBLIC_BUCKET") or "mall4cloud"
    origin = cfg["MORROW_FILE_PUBLIC_ORIGIN"].rstrip("/")
    require(re.fullmatch(r"[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]", bucket) and ".." not in bucket
            and bucket != (cfg.get("MINIO_PRIVATE_BUCKET") or "morrow-private")
            and re.fullmatch(r"https?://[a-zA-Z0-9.-]+(?::[0-9]{1,5})?", origin)
            and len(origin) + len(bucket) <= 150,
            "Invalid public media settings")
    content = source.read_bytes()
    require((source.suffix == ".jpg" and content.startswith(b"\xff\xd8\xff")) or
            (source.suffix == ".png" and content.startswith(b"\x89PNG\r\n\x1a\n")),
            "Invalid release image")
    digest = hashlib.sha256(content).hexdigest()[:24]
    path = f"/{bucket}/morrow-demo/{digest}{source.suffix}"
    status, existing = request(9000, path)
    if status == 404:
        credentials = quote(cfg.get("MINIO_ROOT_USER") or "morrow-local", safe="") + ":" + quote(
            cfg["MINIO_ROOT_PASSWORD"], safe="")
        # docker -e NAME inherits the value without placing it in the process arguments.
        env = {**os.environ, "MC_HOST_demo": "http://" + credentials + "@127.0.0.1:9000"}
        docker("exec", "-i", "-e", "MC_HOST_demo", container, "/usr/bin/mc", "pipe",
               "demo" + path, data=content, env=env)
        status, existing = request(9000, path)
    require(status == 200 and existing == content, "Public MinIO image verification failed")
    return origin + path


def sql(container, statement):
    return docker("exec", "-i", container, "sh", "-c",
                  'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -B --default-character-set=utf8mb4',
                  data=statement.encode())


def products(v):
    return ((v["DEMO_SPU_ID"], v["DEMO_SKU_ID"]), *SECONDARY)


def identity_query(v):
    return f"""SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE
      (uid,sys_type,user_id,username) IN (
        ({v['DEMO_USER_ID']},0,{v['DEMO_USER_ID']},'{v['DEMO_PHONE']}'),
        ({v['TEST_USER_ID']},0,{v['TEST_USER_ID']},'{v['TEST_PHONE']}'),
        ({v['DEMO_SHOP_AUTH_UID']},1,{v['DEMO_SHOP_USER_ID']},'{v['DEMO_SHOP_USERNAME']}'),
        ({v['TEST_SHOP_AUTH_UID']},1,{v['TEST_SHOP_USER_ID']},'{v['TEST_SHOP_USERNAME']}'),
        ({v['MORROW_PLATFORM_AUTH_UID']},2,{v['MORROW_PLATFORM_USER_ID']},'{v['MORROW_PLATFORM_USERNAME']}'));"""


def transaction(cfg, v, image, logo, fresh):
    """Guard template upserts in the same transaction. A failed CHECK aborts the mysql batch."""
    users = f"{v['DEMO_USER_ID']},{v['TEST_USER_ID']}"
    shops = f"{v['DEMO_SHOP_ID']},{v['TEST_SHOP_ID']}"
    staff = f"{v['DEMO_SHOP_USER_ID']},{v['TEST_SHOP_USER_ID']}"
    platform = v["MORROW_PLATFORM_USER_ID"]
    spus = ",".join(pair[0] for pair in products(v))
    skus = ",".join(pair[1] for pair in products(v))
    statements = ["""USE mall4cloud_product;
      CREATE TEMPORARY TABLE demo_guard (ok TINYINT NOT NULL CHECK (ok=1));
      SET TRANSACTION ISOLATION LEVEL SERIALIZABLE;
      START TRANSACTION;
      INSERT INTO demo_guard VALUES (GET_LOCK('morrow.synthetic.course',10));"""]
    if fresh:
        # Refuse any conflicting actor, name, role or catalog key before the legacy upserts.
        statements.append(f"""
        INSERT INTO demo_guard SELECT
          NOT EXISTS (SELECT 1 FROM mall4cloud_auth.auth_account WHERE
            uid IN ({users},{v['DEMO_SHOP_AUTH_UID']},{v['TEST_SHOP_AUTH_UID']},{v['MORROW_PLATFORM_AUTH_UID']})
            OR user_id IN ({users},{staff},{platform})
            OR username IN ('{v['DEMO_PHONE']}','{v['TEST_PHONE']}','{v['DEMO_SHOP_USERNAME']}',
                            '{v['TEST_SHOP_USERNAME']}','{v['MORROW_PLATFORM_USERNAME']}'))
          AND NOT EXISTS (SELECT 1 FROM mall4cloud_user.`user` WHERE user_id IN ({users}))
          AND NOT EXISTS (SELECT 1 FROM mall4cloud_platform.sys_user WHERE sys_user_id={platform})
          AND NOT EXISTS (SELECT 1 FROM mall4cloud_multishop.shop_user WHERE shop_user_id IN ({staff})
               OR (shop_id IN ({shops}) AND code IN ('LOCAL-DEMO','LOCAL-DEMO-2')))
          AND NOT EXISTS (SELECT 1 FROM mall4cloud_multishop.shop_detail WHERE shop_id IN ({shops}))
          AND NOT EXISTS (SELECT 1 FROM mall4cloud_multishop.hot_search WHERE hot_search_id=9910000000001)
          AND NOT EXISTS (SELECT 1 FROM mall4cloud_multishop.index_img WHERE img_id=9910000000001)
          AND NOT EXISTS (SELECT 1 FROM mall4cloud_rbac.role WHERE role_id IN (39001,39002,39003))
          AND NOT EXISTS (SELECT 1 FROM mall4cloud_rbac.role_menu WHERE role_id IN (39001,39002,39003))
          AND NOT EXISTS (SELECT 1 FROM mall4cloud_rbac.user_role WHERE role_id IN (39001,39002,39003))
          AND NOT EXISTS (SELECT 1 FROM category WHERE category_id BETWEEN 9910000001101 AND 9910000001106
              OR category_id IN (9910000001201,9910000001202,9910000001301,9910000001302))
          AND NOT EXISTS (SELECT 1 FROM spu WHERE spu_id IN ({spus}))
          AND NOT EXISTS (SELECT 1 FROM spu_detail WHERE spu_id IN ({spus}))
          AND NOT EXISTS (SELECT 1 FROM sku WHERE sku_id IN ({skus}));""")
        statements.append(render(cfg, v, image))
        statements.append(f"""INSERT INTO mall4cloud_multishop.morrow_shop_name_claim(shop_name,shop_id)
            SELECT shop_name,shop_id FROM mall4cloud_multishop.shop_detail WHERE shop_id IN ({shops});""")
    statements.append(f"""
      INSERT INTO demo_guard SELECT
        (SELECT COUNT(*) FROM mall4cloud_multishop.shop_detail WHERE shop_id IN ({shops})
          AND business_license IN ('SYNTHETIC-LOCAL-DEMO','SYNTHETIC-LOCAL-SECOND-SHOP'))=2
        AND (SELECT COUNT(DISTINCT spu_id) FROM product_spu_review_history WHERE spu_id IN ({spus})
              AND actor_id=0 AND action='LOCAL_SYNTHETIC_SEED_APPROVAL')=4
        AND (SELECT COUNT(*) FROM sku WHERE sku_id IN ({skus}) AND party_code LIKE 'MORROW-DEMO-%')=4
        AND (SELECT COUNT(*) FROM sku_stock WHERE sku_id IN ({skus}))=4
        AND (SELECT COUNT(DISTINCT sku_id) FROM sku_stock WHERE sku_id IN ({skus}))=4
        AND (SELECT COUNT(*) FROM spu_extension WHERE spu_id IN ({spus}))=4
        AND (SELECT COUNT(DISTINCT spu_id) FROM spu_extension WHERE spu_id IN ({spus}))=4;
      UPDATE mall4cloud_multishop.shop_detail SET shop_logo='{logo}' WHERE shop_id IN ({shops})
        AND (shop_logo IS NULL OR shop_logo LIKE '%/morrow-demo/%');
      UPDATE spu SET main_img_url='{image}',img_urls='{image}' WHERE spu_id IN ({spus})
        AND main_img_file_id IS NULL AND main_img_url=img_urls AND main_img_url<>'{image}'
        AND (main_img_url LIKE '%/morrow-demo/%' OR main_img_url LIKE 'https://images.unsplash.com/%');
      UPDATE mall4cloud_multishop.index_img SET img_url='{image}' WHERE img_id=9910000000001
        AND shop_id=0 AND spu_id={v['DEMO_SPU_ID']} AND file_id IS NULL AND img_url<>'{image}'
        AND (img_url LIKE '%/morrow-demo/%' OR img_url LIKE 'https://images.unsplash.com/%');
      USE mall4cloud_user;
      INSERT INTO area(area_id,parent_id,level,area_name)
        VALUES(61,6,1,'陕西省'),(6101,61,2,'西安市'),(610116,6101,3,'长安区')
        ON DUPLICATE KEY UPDATE area_id=VALUES(area_id);
      INSERT INTO mall4cloud_product.demo_guard SELECT COUNT(*)=3 FROM area WHERE
        (area_id,parent_id,level,area_name) IN ((61,6,1,'陕西省'),(6101,61,2,'西安市'),(610116,6101,3,'长安区'));
      UPDATE user_addr SET province_id=61,city_id=6101,area_id=610116
        WHERE ((user_id={v['DEMO_USER_ID']} AND mobile='{v['DEMO_PHONE']}' AND addr='演示地址（非真实收件地址）')
          OR (user_id={v['TEST_USER_ID']} AND mobile='{v['TEST_PHONE']}' AND addr='联调地址（非真实收件地址）'))
          AND province='陕西省' AND city='西安市' AND area='长安区'
          AND province_id IS NULL AND city_id IS NULL AND area_id IS NULL;
      INSERT INTO mall4cloud_product.demo_guard SELECT COUNT(DISTINCT user_id)=2 FROM user_addr
        WHERE user_id IN ({users}) AND province_id>0 AND city_id>0 AND area_id>0;""")
    for table in ("consumer_profile", "morrow_member_profile", "morrow_points_account"):
        statements.append(f"""INSERT INTO {table}(user_id) VALUES ({v['DEMO_USER_ID']}),({v['TEST_USER_ID']})
                               ON DUPLICATE KEY UPDATE user_id=VALUES(user_id);""")
    statements.append("COMMIT;")
    return "\n".join(statements)


def invalidate_catalog(redis, v):
    keys = ["mall4cloud_multishop:hot_search_list::0", "mall4cloud_multishop:index_img::0"]
    for shop in ("0", v["DEMO_SHOP_ID"], v["TEST_SHOP_ID"]):
        keys += ["mall4cloud_multishop:shop_detail:getById:::" + shop,
                 "mall4cloud_product:category_list_all_of_shop:shopId:::" + shop]
        for parent in ("0", "9910000001101", "9910000001102", "9910000001105",
                       "9910000001201", "9910000001301"):
            keys += [f"mall4cloud_product:{prefix}:::{shop}:{parent}"
                     for prefix in ("category_list", "category_list:shopIdAndParentId")]
    for spu, sku in products(v):
        keys.extend(f"mall4cloud_product:{prefix}:::{spu}" for prefix in
                    ("spu", "spu_extension", "sku_list", "sku_of_spu_detail_list"))
        keys.append("mall4cloud_product:sku:by_id:::" + sku)
    deleted = docker("exec", redis, "sh", "-c", 'REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli --raw DEL "$@"',
                     "sh", *keys)
    require(deleted.isdigit(), "Catalog cache invalidation failed")


def get_data(port, path, headers=None):
    status, data = request(port, path, headers=headers)
    require(status == 200, f"Service on port {port} returned HTTP {status}")
    envelope = json.loads(data)
    require(envelope.get("code") == "00000" and isinstance(envelope.get("data"), dict),
            f"Invalid service response on port {port}")
    return envelope["data"]


def sync_search(cfg, v):
    # Use the same authoritative projection as SpuCanalListener. In particular,
    # stock, saleability, review state and prices must not come from the template.
    headers = {cfg["MORROW_FEIGN_KEY"]: cfg["MORROW_FEIGN_SECRET"]}
    auth = base64.b64encode(("elastic:" + cfg["ELASTIC_PASSWORD"]).encode()).decode()
    for spu, _ in products(v):
        doc = get_data(9104, "/feign/insider/product/loadEsProductBO?spuId=" + spu, headers)
        require(str(doc.get("spuId")) == spu and str(doc.get("shopId")) in
                (v["DEMO_SHOP_ID"], v["TEST_SHOP_ID"]) and doc.get("spuName")
                and type(doc.get("hasStock")) is bool, "Incorrect product projection")
        for name in ("spuId", "shopId", "categoryId", "primaryCategoryId", "secondaryCategoryId",
                     "shopPrimaryCategoryId", "shopSecondaryCategoryId", "priceFee", "marketPriceFee"):
            if doc.get(name) is not None:
                doc[name] = int(doc[name])
        status, result = request(int(cfg["MORROW_ELASTIC_PORT"]),
            f"/product/_update/{spu}?refresh=wait_for&retry_on_conflict=3", "POST",
            {"Authorization": "Basic " + auth, "Content-Type": "application/json"},
            json.dumps({"doc": doc, "doc_as_upsert": True}).encode())
        require(status in (200, 201) and json.loads(result).get("_id") == spu,
                f"Product index synchronization failed (HTTP {status})")


def check_store(v, image):
    spu = v["DEMO_SPU_ID"]
    page = get_data(5180, "/api/mall4cloud_search/ua/search/simple_page?pageNum=1&pageSize=10&keyword=Java")
    found = any(str(item.get("spuId")) == spu for group in page["list"] for item in group["spus"])
    require(found, "Demo product missing from public search")
    detail = get_data(5180, "/api/mall4cloud_product/ua/spu/prod_info?spuId=" + spu)
    require(str(detail.get("spuId")) == spu and detail.get("saleStatus") == "ON_SALE"
            and detail.get("mainImgUrl") == image, "Demo product detail unavailable or wrong image origin")
    sku = next((item for item in detail["skus"] if str(item.get("skuId")) == v["DEMO_SKU_ID"]), None)
    require(sku is not None and type(sku.get("stock")) is int and sku["stock"] >= 0,
            "Demo SKU stock unavailable")
    return sku["stock"]


def install(cfg):
    v = fixtures(cfg)
    project = cfg["MORROW_COMPOSE_PROJECT"]
    mysql, redis, minio, elastic = (owned(project, name)
                                  for name in ("mysql", "redis", "minio", "elasticsearch"))
    require(docker("port", minio, "9000/tcp") == "127.0.0.1:9000" and
            docker("port", elastic, "9200/tcp") == "127.0.0.1:" + cfg["MORROW_ELASTIC_PORT"],
            "Incorrect MinIO or search instance binding")
    count = sql(mysql, identity_query(v))
    require(count in ("0", "5"), "Partial synthetic identities; existing records left intact")
    fresh = count == "0"
    image = publish(cfg, minio, DIST / "consumer/daily-inspiration.jpg")
    logo = publish(cfg, minio, next((DIST / "assets").glob("morrow-mark-*.png")))
    sql(mysql, transaction(cfg, v, image, logo, fresh))
    require(sql(mysql, identity_query(v)) == "5", "Synthetic identity verification failed")
    invalidate_catalog(redis, v)
    for attempt in range(4):
        try:
            sync_search(cfg, v)
            stock = check_store(v, image)
            break
        except (Failure, OSError, http.client.HTTPException):
            if attempt == 3:
                raise
            time.sleep(3)
    return {"status": "PASS", "installed": fresh, "indexed": 4, "demoSkuStock": stock,
            "stockAvailable": stock > 0, "mediaVerified": True}


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--env", type=Path, required=True)
    parser.add_argument("--runtime", type=Path, required=True)
    args = parser.parse_args()
    try:
        print(json.dumps(install(settings(args.env, args.runtime))))
    except Failure as exc:
        raise SystemExit("Demo fixture failed: " + str(exc)) from None
    except Exception as exc:
        raise SystemExit("Demo fixture failed: " + type(exc).__name__) from None


if __name__ == "__main__":
    main()
