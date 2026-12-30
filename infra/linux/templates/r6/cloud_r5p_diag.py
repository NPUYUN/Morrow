"""TEST aggregate counters only. No account or transaction identifiers."""
import os,sys,json,time,shutil
from pathlib import Path
sys.path.insert(0,'infra/linux')
import demo_cloud as d,ecs_runtime as e
from cloud_r5p_candidate import guard,mounted
guard()
e.inspect_stack()
mounted(True)
db=d.owned(e.PROJECT,'mysql')
r=e.RUNTIME
step=sys.argv[1]
assert step in ('patch','restored','start','smoke','read','addresses','single','a','b','c','d','dupes','end','retired','check')
dest=r/('result-diag5-'+step+'.json')
assert step=='check' or not os.path.lexists(dest)
data=d.sql(db,"""
SELECT 'deadlocks',COUNT FROM information_schema.innodb_metrics WHERE NAME='lock_deadlocks';
SELECT 'maxDbConnectionsUsed',VARIABLE_VALUE FROM performance_schema.global_status WHERE VARIABLE_NAME='Max_used_connections';
SELECT 'dbThreadsConnected',VARIABLE_VALUE FROM performance_schema.global_status WHERE VARIABLE_NAME='Threads_connected';
SELECT 'dbUptime',VARIABLE_VALUE FROM performance_schema.global_status WHERE VARIABLE_NAME='Uptime';
SELECT 'rowTimeouts',COUNT FROM information_schema.innodb_metrics WHERE NAME='lock_timeouts';
SELECT 'currentRowWaits',COUNT FROM information_schema.innodb_metrics WHERE NAME='lock_row_lock_current_waits';
SELECT 'addressInsertErrors',COALESCE(SUM(sum_errors),0) FROM performance_schema.events_statements_summary_by_digest WHERE digest_text LIKE 'INSERT INTO `user_addr` %';
SELECT 'pointsQueryErrors',COALESCE(SUM(sum_errors),0) FROM performance_schema.events_statements_summary_by_digest WHERE digest_text LIKE 'SELECT %`morrow_points_batch`%';
SELECT 'priceErrors',COALESCE(SUM(sum_errors),0) FROM performance_schema.events_statements_summary_by_digest WHERE digest_text LIKE 'INSERT INTO `order_item_commercial_price` %';
SELECT 'stockInsertErrors',COALESCE(SUM(sum_errors),0) FROM performance_schema.events_statements_summary_by_digest WHERE digest_text LIKE 'INSERT INTO `sku_stock_lock` %';
SELECT 'reservationMutexHeld',COUNT(*) FROM performance_schema.metadata_locks WHERE OBJECT_TYPE='USER LEVEL LOCK' AND OBJECT_NAME LIKE 'morrow.stock.resv:%';
""")
info={k:int(v) for k,v in (line.split() for line in data.splitlines())}
assert {'deadlocks','dbUptime','rowTimeouts','currentRowWaits','addressInsertErrors','pointsQueryErrors','priceErrors','stockInsertErrors','reservationMutexHeld'}<=info.keys()
info['utc']=time.strftime('%FT%TZ',time.gmtime())
info.update(when=time.strftime('%FT%T%z'),step=step,availMiB=int(next(l.split()[1] for l in Path('/proc/meminfo').read_text().splitlines() if l.startswith('MemAvailable:')))//1024,freeGiB=round(shutil.disk_usage(r).free/2**30,1))
if step!='check': e.atomic_private(dest,json.dumps(info))
print(json.dumps(info),flush=True)
