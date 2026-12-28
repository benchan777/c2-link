"""Adapt the two pinned transport front ends to return the same snapshot."""
from pathlib import Path
import os, shutil, subprocess, sys

root = Path(__file__).resolve().parent
out = Path(sys.argv[1]).resolve()
rev = 'c39974cfd63111245c5a021e4a368076fb8a7e0c'
src = Path(os.environ.get('C2_KM_SOURCE', out/'source'))
if not (src/'.git').exists():
    subprocess.run(['git','init',str(src)],check=True)
def git(*args):
    return subprocess.check_output(['git','-C',str(src),*args],text=True).strip()
if subprocess.call(['git','-C',str(src),'cat-file','-e',rev],stderr=subprocess.DEVNULL):
    git('fetch','--depth=1','https://github.com/benchan777/km003c-recordings.git',rev)
git('checkout','--detach',rev)
if git('rev-parse','HEAD') != rev or git('status','--porcelain'):
    raise SystemExit('Unexpected KM003C dependency revision or local changes')
for name in ['km003c-rust','android/native']:
    shutil.copytree(src/name,out/name,dirs_exist_ok=True)

def adapt(path, changes):
    file=out/path
    code=file.read_text()
    for before,after in changes:
        if code.count(before)!=1:
            raise ValueError(before)
        code=code.replace(before,after)
    file.write_text(code+'\nmod project;\n')
    for f in ('project.rs','processed.txt','samples.bin','raw.json'):
        shutil.copy(root/f,file.parent)
    with (file.parent/'project.rs').open('a') as dest:
        dest.write((root/'snapshot.rs').read_text())

adapt('android/native/src/lib.rs',[
    ('    async fn transfer(', '''    #[unsafe(no_mangle)]
    pub extern "system" fn Java_app_c2link_monitor_KmBridge_restore(
        mut unowned: EnvUnowned, _: JObject, bytes:jni::objects::JByteArray, legacy:jboolean
    )->jbyteArray{
        unowned.with_env(|env| -> jni::errors::Result<jbyteArray> {
            let data=env.convert_byte_array(&bytes)?;
            let result=project::restore(&data,legacy).unwrap_or_default();
            Ok(env.byte_array_from_slice(&result)?.into_raw())
        }).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
    }

    async fn transfer('''),
    ('Java_com_km003c_recordings_Bridge_read','Java_app_c2link_monitor_KmBridge_read'),
    ('        drop(meter);','''        let after = UsbStage::Catalog.run(meter.request_log_metadata()).await?;
        selected(after, &key)?;
        drop(meter);'''),
    ('Ok(output(log, raw))','if raw { Ok(project::snapshot(&log)) } else { Ok(output(log, false)) }'),
])
adapt('km003c-rust/km003c-cli/src/bin/offline_log.rs',[
    ('    let args = Args::parse();','''    if let Some(mode)=std::env::args().nth(1).filter(|v|v=="--restore-km" || v=="--upgrade-km") {
        let bytes=std::fs::read(std::env::args().nth(2).ok_or("Missing recording")?)?;
        let output=project::restore(&bytes,mode=="--upgrade-km").ok_or("Invalid KM003C archive")?;
        std::io::stdout().write_all(&output)?;
        return Ok(());
    }
    let args = Args::parse();'''),
    ('map(metadata_json)', '''map(|entry| {
        let mut obj=metadata_json(entry);
        obj["key"]=json!(hex::encode(entry.to_bytes()));
        obj
    })'''),
    ('if !selection_matches(&metadata,', '''let key=hex::encode(metadata.to_bytes());
            if std::env::var("C2_ENTRY").as_deref()!=Ok(key.as_str())
                || entries.iter().filter(|e| e.to_bytes()==metadata.to_bytes()).count()!=1
                || !selection_matches(&metadata,'''),
    ('            drop(device);\n            write_log', '''            let after=UsbStage::Catalog.run(device.request_log_metadata()).await?;
            if after.get(index)!=Some(&log.metadata) {
                return Err(KMError::RecordingChanged.app_message("Checking recording").into());
            }
            drop(device);
            write_log'''),
    ('OutputFormat::Json => write_json(&mut writer, log)?','OutputFormat::Json => writer.write_all(&project::snapshot(log))?'),
])
