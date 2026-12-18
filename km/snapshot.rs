
pub fn snapshot(log:&km003c_lib::OfflineLog)->Vec<u8> {
    use km003c_lib::recording_json::{Layout,write_recording};
    let mut signed=Vec::new();
    write_recording(&mut signed,log,Layout::Compact).expect("in-memory JSON");
    let (csv,original,events,uncertain)=project(&log.to_bytes(),log.metadata.interval_millis() as u64);
    serde_json::to_vec(&serde_json::json!({
        "wire":hex::encode([b"C2KM1\n".as_slice(),&log.metadata.to_bytes(),&log.to_bytes()].concat()),
        "key":hex::encode(log.metadata.to_bytes()),
        "signed":String::from_utf8(signed).unwrap(),
        "csv":csv,"original":original,"events":events,"uncertain":uncertain
    })).unwrap()
}

// Normalize 2.17 exports on upgrade. The archive contains only the exact catalog
// entry and signed integer samples. This code never opens a USB interface.
pub fn restore(input:&[u8], legacy:bool)->Option<Vec<u8>>{
    use km003c_lib::{OfflineLog,LogMetadata,offline::FinalCounters};
    let mut packed=Vec::new();
    let body=if legacy {
        let root:serde_json::Value=serde_json::from_slice(input).ok()?;
        let m=&root["metadata"];
        let rows=root["samples"].as_array()?;
        if rows.is_empty() || rows.len()>65535 || m["sample_count"].as_u64()? != rows.len() as u64{return None}
        for b in m["filename_raw"].as_array()? {packed.push(u8::try_from(b.as_u64()?).ok()?);}
        if packed.len()!=16{return None}
        packed.push(u8::try_from(m["completion_marker"].as_u64()?).ok()?);
        let ms=m["interval_ms"].as_u64()?;
        if ms%1000!=0{return None}
        packed.push(u8::try_from(ms/1000).ok()?);
        for k in ["sample_count","max_samples","flags"] {
            packed.extend(u16::try_from(m[k].as_u64()?).ok()?.to_le_bytes());
        }
        packed.extend(u32::try_from(m["recorded_duration_seconds"].as_u64()?).ok()?.to_le_bytes());
        for k in ["final_charge_uah","final_energy_uwh"] {
            packed.extend(i32::try_from(m[k].as_i64()?).ok()?.to_le_bytes());
        }
        packed.extend(u32::try_from(m["data_offset"].as_u64()?).ok()?.to_le_bytes());
        packed.extend(hex::decode(m["reserved_tail"].as_str()?).ok()?);
        if packed.len()!=48{return None}
        for (i,r) in rows.iter().enumerate(){
            if r["index"].as_u64()? != i as u64{return None}
            for k in ["voltage_uv","current_ua","charge_uah","energy_uwh"] {
                packed.extend(i32::try_from(r[k].as_i64()?).ok()?.to_le_bytes());
            }
        }
        packed.as_slice()
    } else {input.strip_prefix(b"C2KM1\n")?};
    let meta=LogMetadata::from_bytes(body.get(..48)?).ok()?;
    if meta.sample_count==0 || meta.to_bytes()!=body[..48] {return None}
    let log=OfflineLog::decode_with_counters(meta,&body[48..],FinalCounters::Preserve).ok()?;
    Some(snapshot(&log))
}

#[test]
fn archive_round_trip(){
    let first=restore(include_bytes!("raw.json"),true).unwrap();
    let value:serde_json::Value=serde_json::from_slice(&first).unwrap();
    let mut bytes=hex::decode(value["wire"].as_str().unwrap()).unwrap();
    assert_eq!(restore(&bytes,false).unwrap(),first);
    bytes.pop();
    assert!(restore(&bytes,false).is_none());
}
