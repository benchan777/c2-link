from pathlib import Path
import subprocess,tempfile,sys
if not __debug__:raise RuntimeError("Assertions required")
import hashlib,plistlib,struct,zipfile
z=zipfile.ZipFile(sys.argv[1])
assert not z.testzip()
prefix='C2 Link.app/Contents/'
info=z.read(prefix+'Info.plist')
expected=plistlib.loads((Path(__file__).resolve().parents[1]/"mac/Info.plist").read_bytes())
for key in ("CFBundleShortVersionString","CFBundleVersion"):
 assert plistlib.loads(info)[key]==expected[key]
res=z.read(prefix+'_CodeSignature/CodeResources')
helper=prefix+'MacOS/offline-log'
assert z.getinfo(helper).external_attr>>16&0o111
assert struct.unpack_from('<II',z.read(helper))==(0xfeedfacf,0x100000c)
b=z.read(prefix+'MacOS/C2 Link')
assert struct.unpack_from('<II',b)==(0xfeedfacf,0x100000c)

assert plistlib.loads(info)['CFBundleIdentifier']=='local.c2link.monitor'
assert plistlib.loads(info)['LSMinimumSystemVersion']=='27.0'
assert z.getinfo(prefix+'MacOS/C2 Link').external_attr>>16&0o111
icon=z.read(prefix+'Resources/C2Link.icns')
assert plistlib.loads(res)['files2']['Resources/C2Link.icns']['hash2']==hashlib.sha256(icon).digest()
platform=False
o=32
for _ in range(struct.unpack_from('<I',b,16)[0]):
 cmd,size=struct.unpack_from('<II',b,o)
 if cmd==50:
  assert struct.unpack_from('<III',b,o+8)==(1,27<<16,(26<<16)+256)
  platform=True
 if cmd==29:
  assert platform
  off=struct.unpack_from('<I',b,o+8)[0];slots={}
  for j in range(struct.unpack_from('>I',b,off+8)[0]):
   k,a=struct.unpack_from('>II',b,off+12+8*j);a+=off
   slots[k]=b[a:a+struct.unpack_from('>I',b,a+4)[0]]
  cd=slots[0];h,_,special,num,end=struct.unpack_from('>5I',cd,16)
  page=1<<cd[39]
  assert end==off and special>=3 and num==(end+page-1)//page
  for i,data in enumerate([info,slots[2],res],1):assert hashlib.sha256(data).digest()==cd[h-i*32:h-i*32+32]
  for i in range(num):assert hashlib.sha256(b[page*i:min(end,page*(i+1))]).digest()==cd[h+i*32:h+32*i+32]
  with tempfile.TemporaryDirectory() as d:
   path=Path(d)/"cd"
   path.write_bytes(cd)
   subprocess.run(["openssl","cms","-verify","-inform","DER","-binary","-content",str(path),"-nointern","-certfile",str(Path(__file__).with_name("release.crt")),"-noverify"],input=slots[0x10000][8:],stdout=subprocess.DEVNULL,check=True)
  print("Verified",num,"pages, Mac bundle, signing certificate and platform")
  break
 o+=size
else:raise ValueError
