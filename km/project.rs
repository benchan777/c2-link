use std::collections::BTreeSet;
use std::fmt::Write;

// Accumulate throughput in integer micro-units. Always compare adjacent source
// values, never use a repaired point as the next measurement.
fn track(x: &[i64], events: &mut BTreeSet<usize>, uncertain: &mut BTreeSet<usize>) -> Vec<i64> {
    let mut y=vec![0;x.len()];
    y[0]=x[0].abs();
    let mut i=1;
    while i<x.len() {
        let (b,c)=(x[i-1],x[i]);
        let (p,q,d)=(b.abs(),c.abs(),(c-b).abs());
        let next=x.get(i+1).copied();
        let falling=i>1 && p<x[i-2].abs();
        let near=b*c>=0 && p>=10 && !falling && 100*q<=15*p;
        if near {
            let mut end=i;
            while end<x.len() && x[end]==0 {end+=1}
            let long=end-i>=3 && end<x.len() && b*x[end]>0 && (b-x[end]).abs()<=p/20;
            let rebound=if long {
                events.insert(i); uncertain.insert(i); Some(end)
            } else {
                (i+1..(i+3).min(x.len())).find(|&j| b*x[j]>0 && x[j].abs()*5>=4*p)
            };
            if let Some(j)=rebound {
                let base=y[i-1];
                y[i..j].fill(base);
                y[j]=base+(x[j]-b).abs();
                i=j+1;
                continue
            }
        }
        let reset=near && next.is_some_and(|n| (q..=p/2).contains(&n.abs()));
        let left=if i>=2 {(b-x[i-2]).abs()} else {0};
        let right=next.map_or(0,|n|(n-c).abs());
        let jump=(b*c<0 || q<p) && d>8*10.max(left).max(right);
        if reset || jump || (q<p && !falling && next.is_some_and(|n| n!=0 && n.abs()<q)) {events.insert(i);}
        if jump && !reset {uncertain.insert(i);}
        y[i]=y[i-1]+if reset {q} else if jump || (near && next.is_none()) {0} else {d};
        i+=1;
    }
    y
}

fn decimal(n:f64,digits:usize)->String {
    let s=format!("{n:.digits$}");
    if digits==0 {s} else {s.trim_end_matches('0').trim_end_matches('.').to_owned()}
}
fn compact(n:f64)->String {
    decimal(n,if n==0. {0} else {(5-n.log10().floor() as i32).clamp(0,12) as usize})
}
fn micro(n:i64)->String { format!("{}.{:06}",n/1000000,n%1000000) }

pub fn project(bytes:&[u8],ms:u64)->(String,String,Vec<usize>,Vec<usize>) {
    assert!(!bytes.is_empty() && bytes.len()%16==0);
    let rows:Vec<[i64;4]>=bytes.chunks_exact(16).map(|r|std::array::from_fn(|k|
        i32::from_le_bytes(r[4*k..4*k+4].try_into().unwrap()) as i64)).collect();
    let mut events=BTreeSet::new();
    let mut uncertain=BTreeSet::new();
    let mut counter=|k:usize|track(&rows.iter().map(|r|r[k]).collect::<Vec<_>>(),&mut events,&mut uncertain);
    let ah=counter(2);
    let wh=counter(3);
    let mut csv="Voltage(V),Current(A),Power(W),Resistance(R),Energy(Wh),Capacity(Ah),Time(ms)\r\n".to_owned();
    let mut original=csv.clone();
    for (i,[v,a,q,e]) in rows.into_iter().enumerate() {
        let t=i as u64*ms;
        let v=v.abs() as f64/1e6;
        let a=a.abs() as f64/1e6;
        let ratio=|x:f64,y:f64|if y==0. {0.} else {x/y};
        write!(original,"{v},{a},{:.12},{:.6},{},{},{t}\r\n",v*a,ratio(v,a),micro(e.abs()),micro(q.abs())).unwrap();
        let v=decimal(v,3);
        let a=decimal(a,3);
        let (x,y)=(v.parse::<f64>().unwrap(),a.parse::<f64>().unwrap());
        write!(csv,"{v},{a},{},{},{},{},{t}\r\n",compact(x*y),compact(ratio(x,y)),micro(wh[i]),micro(ah[i])).unwrap();
    }
    (csv,original,events.into_iter().collect(),uncertain.into_iter().collect())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn fixture(){
        let (csv,raw,events,unknown)=project(include_bytes!("samples.bin"),1000);
        assert_eq!(csv,include_str!("processed.txt").replace("\r\n","\n").replace('\n',"\r\n"));
        assert!(raw.ends_with(",0.001400,0.000280,5000\r\n"));
        assert_eq!(events,[3]);assert!(unknown.is_empty());
    }
    #[test]
    fn rebound(){
        let mut u=BTreeSet::new();
        assert_eq!(track(&[0,-280,-560,0,-280,-560],&mut BTreeSet::new(),&mut u),[0,280,560,560,560,560]);
        assert_eq!(track(&[100,0,0,0,102],&mut BTreeSet::new(),&mut u),[100,100,100,100,102]);
        assert!(u.contains(&1));
    }
}
