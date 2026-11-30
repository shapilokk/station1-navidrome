"""Build the Station 1 Navidrome bridge and the one-file AliceBridge installers.

Tools are taken from JAVA_HOME / STATION_ANDROID_JAR / STATION_R8_JAR when set; otherwise
pinned copies are downloaded into tools/ and verified by SHA-256 (the JDK only on Windows x64).
"""
from pathlib import Path
import base64, gzip, hashlib, io, os, platform, shutil, subprocess, sys, tarfile, urllib.request, zipfile

ROOT=Path(__file__).resolve().parent
WORK=Path(os.environ.get('STATION_NAVIDROME_BUILD_DIR',str(ROOT/'tools')))
DIST=ROOT/'dist'
EXE='.exe' if os.name=='nt' else ''
PLATFORM=('https://dl.google.com/android/repository/platform-23_r03.zip',
          '4b4bcddead3319708275c54c76294707bfaa953d767e34f1a5b599f3edd0076c')
R8=('https://dl.google.com/dl/android/maven2/com/android/tools/r8/8.3.37/r8-8.3.37.jar',
    '59753e70a74f918389cc87f1b7d66b5c0862932559167425708ded159e3de439')
JDK_WINDOWS=('https://github.com/adoptium/temurin17-binaries/releases/download/jdk-17.0.13%2B11/OpenJDK17U-jdk_x64_windows_hotspot_17.0.13_11.zip',
             '6b64255e1bd690b09a135d44ac6b0d6bd4490728a8bad81904941d2789d394c0')
SOURCES=['AliceVoice','CommandParser','Fuzzy','Item','NavidromeService','NavidromeTool','Player','StreamProxy','Subsonic']

def sha256(path):
    digest=hashlib.sha256()
    with open(path,'rb') as f:
        for block in iter(lambda:f.read(1<<20),b''):digest.update(block)
    return digest.hexdigest()
def fetch(url,expected,target):
    if target.is_file() and sha256(target)==expected:return target
    print('Downloading',url)
    partial=target.with_suffix(target.suffix+'.part')
    with urllib.request.urlopen(url) as response,open(partial,'wb') as out:shutil.copyfileobj(response,out)
    actual=sha256(partial)
    if actual!=expected:partial.unlink();sys.exit(f'SHA-256 mismatch for {url}: {actual}')
    partial.replace(target);return target
def java_home():
    if os.environ.get('JAVA_HOME') and (Path(os.environ['JAVA_HOME'])/'bin'/('javac'+EXE)).is_file():return Path(os.environ['JAVA_HOME'])
    if os.name!='nt' or platform.machine().lower() not in ('amd64','x86_64'):sys.exit('Set JAVA_HOME to a JDK 17')
    home=WORK/'jdk-17.0.13+11'
    if not (home/'bin'/'javac.exe').is_file():
        with zipfile.ZipFile(fetch(*JDK_WINDOWS,WORK/'jdk17.zip')) as z:z.extractall(WORK)
    return home
def android_jar():
    if os.environ.get('STATION_ANDROID_JAR'):return Path(os.environ['STATION_ANDROID_JAR'])
    target=WORK/'android-23.jar'
    if not target.is_file():
        with zipfile.ZipFile(fetch(*PLATFORM,WORK/'platform-23_r03.zip')) as z:target.write_bytes(z.read('android-6.0/android.jar'))
    return target
def r8_jar():
    return Path(os.environ['STATION_R8_JAR']) if os.environ.get('STATION_R8_JAR') else fetch(*R8,WORK/'r8-8.3.37.jar')

def run(*args):subprocess.run([str(a) for a in args],check=True)
def zip_bytes(items):
    out=io.BytesIO()
    with zipfile.ZipFile(out,'w',compression=zipfile.ZIP_DEFLATED) as z:
        for name,data in sorted(items.items()):
            entry=zipfile.ZipInfo(name,(2000,1,1,0,0,0));entry.compress_type=zipfile.ZIP_DEFLATED;z.writestr(entry,data)
    return out.getvalue()

def main():
    WORK.mkdir(parents=True,exist_ok=True);DIST.mkdir(exist_ok=True)
    java=java_home()/'bin';android=android_jar();r8=r8_jar()
    classes=WORK/'classes'
    shutil.rmtree(classes,ignore_errors=True);classes.mkdir()
    run(java/('javac'+EXE),'-J-Xmx512m','--release','7','-Xlint:-options','-encoding','UTF-8','-cp',android,'-d',classes,
        *[ROOT/'src'/(name+'.java') for name in SOURCES],ROOT/'Check.java')
    run(java/('java'+EXE),'-Xmx512m','-Dfile.encoding=UTF-8','-cp',str(classes)+os.pathsep+str(android),'Check')
    (WORK/'classes.jar').write_bytes(zip_bytes({p.relative_to(classes).as_posix():p.read_bytes() for p in classes.rglob('*.class') if not p.name.startswith('Check')}))
    dexed=WORK/'dex.jar'
    run(java/('java'+EXE),'-Xmx512m','-cp',r8,'com.android.tools.r8.D8','--release','--min-api','23','--no-desugaring','--lib',android,'--output',dexed,WORK/'classes.jar')
    with zipfile.ZipFile(dexed) as z:jar=zip_bytes({n:z.read(n) for n in z.namelist()})
    (DIST/'navidrome.jar').write_bytes(jar)

    files={'navidrome.jar':jar,'boot.sh':(ROOT/'boot.sh').read_bytes(),'control.sh':(ROOT/'control.sh').read_bytes()}
    for name in ('boot.sh','control.sh'):
        if b'\r' in files[name]:sys.exit(f'{name} must use LF line endings')
    files['files.sha256']=''.join(hashlib.sha256(data).hexdigest()+'  '+name+'\n' for name,data in sorted(files.items())).encode()
    out=io.BytesIO()
    with tarfile.open(fileobj=out,mode='w',format=tarfile.USTAR_FORMAT) as archive:
        for name,data in sorted(files.items()):
            item=tarfile.TarInfo(name);item.size=len(data);item.mode=0o644;item.mtime=0;archive.addfile(item,io.BytesIO(data))
    payload=gzip.compress(out.getvalue(),mtime=0)
    encoded=base64.b64encode(payload).decode()
    script=(ROOT/'install.template.sh').read_text(encoding='utf8').replace('\r\n','\n')
    script=script.replace('__PAYLOAD_SHA__',hashlib.sha256(payload).hexdigest())
    script=script.replace('__PAYLOAD__','\n'.join(encoded[i:i+76] for i in range(0,len(encoded),76)))
    assert '__PAYLOAD' not in script
    installer=script.encode('utf8')
    (DIST/'install.sh').write_bytes(installer)
    print('One-file installer:',DIST/'install.sh','SHA256',hashlib.sha256(installer).hexdigest())
    windows=(ROOT/'install.template.ps1').read_text(encoding='utf8')
    windows=windows.replace('__INSTALLER_SHA256__',hashlib.sha256(installer).hexdigest()).replace('__INSTALLER_BASE64__',base64.b64encode(installer).decode())
    assert '__INSTALLER_' not in windows
    (DIST/'install.ps1').write_text(windows,encoding='utf-8-sig',newline='\n')
    print('Windows installer:',DIST/'install.ps1')

if __name__=='__main__':main()
