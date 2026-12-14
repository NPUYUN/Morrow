"""Explicit private-LAN TCP relay for Android internal builds; no firewall or global network changes."""
import argparse,asyncio,ipaddress
parser=argparse.ArgumentParser();parser.add_argument('--listen-address',required=True);args=parser.parse_args();address=ipaddress.ip_address(args.listen_address)
networks=[ipaddress.ip_network(n)for n in ['10.0.0.0/8','172.16.0.0/12','192.168.0.0/16']]
if address.version!=4 or not any(address in n for n in networks):raise SystemExit('Use an explicitly assigned RFC1918 IPv4 address; wildcard/public listeners are refused')
async def relay(reader,writer,port):
 try:
  upstream,remote=await asyncio.open_connection('127.0.0.1',port)
  async def pump(source,target):
   try:
    while data:=await source.read(65536):target.write(data);await target.drain()
   finally:target.close()
  await asyncio.gather(pump(reader,remote),pump(upstream,writer))
 except (OSError,ConnectionError):writer.close()
async def main():
 servers=[]
 try:
  for port in [8000,9000]:servers.append(await asyncio.start_server(lambda r,w,p=port:relay(r,w,p),str(address),port))
  print('Android LAN gateway and object relay:',str(address),'ports 8000,9000',flush=True)
  await asyncio.gather(*(server.serve_forever()for server in servers))
 finally:
  for server in servers:server.close();await server.wait_closed()
try:asyncio.run(main())
except KeyboardInterrupt:pass
