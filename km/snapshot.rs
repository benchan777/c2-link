
pub fn snapshot(log:&km003c_lib::OfflineLog)->Vec<u8> {
    use km003c_lib::recording_json::{Layout,write_recording};
    let mut signed=Vec::new();
    write_recording(&mut signed,log,Layout::Compact).expect("in-memory JSON");
    let (csv,original,events,uncertain)=project(&log.to_bytes(),log.metadata.interval_millis() as u64);
    serde_json::to_vec(&serde_json::json!({
        "key":hex::encode(log.metadata.to_bytes()),
        "signed":String::from_utf8(signed).unwrap(),
        "csv":csv,"original":original,"events":events,"uncertain":uncertain
    })).unwrap()
}
