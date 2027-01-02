//! Pure scheduling and screen-off anomaly model. Android owns sampling, timers,
//! usage permission, counters, lifecycle and persistence; no background Rust I/O.
#![cfg_attr(not(test), no_std)]
#[cfg(not(test))]
#[panic_handler]
fn panic(_: &core::panic::PanicInfo<'_>) -> ! {
    unsafe extern "C" { fn abort() -> !; }
    unsafe { abort() }
}
#[cfg(all(not(test), target_os = "android"))]
#[no_mangle]
pub extern "C" fn rust_eh_personality() -> ! {
    unsafe extern "C" { fn abort() -> !; }
    unsafe { abort() }
}

const EMPTY: i64 = -1;
const QUIET_BPS: f64 = 16_000.0;
const SAVER_MS: i64 = 4_000;
const SLOWEST_MS: i64 = 6_000;
const MAX_GAP_MS: i64 = 30_000;
const STEP_MS: i64 = 1_000;
const QUIET_BEFORE: i64 = 4_000;

/// [Last, quiet-start, unknown-start]; -1 denotes no evidence. Invalid state
/// is rejected transactionally. No heap, JNI handle or app-owned pointer stored.
fn delay_ms(state: &mut [i64;3], chosen: i64, bps: f64, saver: bool, now: i64) -> Option<i64> {
    if !(1..=60_000).contains(&chosen) || now < 0 || state.iter().any(|&x| x < EMPTY)
        || state[1] > state[0] || state[2] > state[0]
        || (state[1] != EMPTY && state[2] != EMPTY) { return None; }
    if state[0] != EMPTY && (now < state[0] || now-state[0] > MAX_GAP_MS) {
        *state = [EMPTY;3];
    }
    state[0] = now;
    let base = if saver { chosen.max(SAVER_MS) } else { chosen };
    let duration = if !bps.is_finite() || bps < 0.0 {
        state[1] = EMPTY;
        if state[2] == EMPTY { state[2] = now; }
        now-state[2]
    } else if bps < QUIET_BPS {
        state[2] = EMPTY;
        if state[1] == EMPTY { state[1] = now; }
        now-state[1]
    } else {
        state[1] = EMPTY;
        state[2] = EMPTY;
        0
    };
    let steps = ((duration - QUIET_BEFORE).max(0)/2_000).min(6);
    Some(base.max((base+steps*STEP_MS).min(SLOWEST_MS)))
}

/// SAFETY: bridge supplies a local writable exactly three-element state array.
/// Rust only publishes a successful complete transition.
#[no_mangle]
pub unsafe extern "C" fn netspeed_pacing(state:*mut i64, len:usize, chosen:i64, bps:f64, saver:bool, now:i64)->i64 {
    if state.is_null() || len!=3{return -1;}
    let s=unsafe{&mut *state.cast::<[i64;3]>()};
    delay_ms(s,chosen,bps,saver,now).unwrap_or(-1)
}

// The platform's libm supplies the two elementary operations; no new Cargo
// dependency or allocator. Both inputs are checked positive/finite below.
// Keeping operations in the same order as the Kotlin policy preserves its model.
#[cfg(not(test))]
fn ln(x:f64)->f64 {unsafe extern "C"{fn log(x:f64)->f64;} unsafe{log(x)}}
#[cfg(test)]
fn ln(x:f64)->f64 {x.ln()}
#[cfg(not(test))]
fn sqrt(x:f64)->f64 {unsafe extern "C"{#[link_name="sqrt"]fn c_sqrt(x:f64)->f64;} unsafe{c_sqrt(x)}}
#[cfg(test)]
fn sqrt(x:f64)->f64 {x.sqrt()}

fn observe(count:i32, mean:f64, variance:f64, duration:i64, bytes:i64) -> Option<[f64;4]> {
    if !(0..=1000).contains(&count) || !mean.is_finite() || !variance.is_finite() || variance<0.0
        || duration<600_000 || bytes<0 {return None;}
    let value=ln(1.0+bytes as f64/1_000.0/(duration as f64/3_600_000.0));
    let unusual=count>=8 && bytes>=20_000_000 && value>mean+2.5*sqrt(variance).max(0.6);
    if count==0 {return Some([1.0,value,0.0,0.0]);}
    let weight=(1.0/(count+1) as f64).max(0.08);
    let difference=value-mean;
    let new_mean=mean+weight*difference;
    let new_var=(1.0-weight)*(variance+weight*difference*difference);
    if !new_mean.is_finite() || !new_var.is_finite() || new_var<0.0 {return None;}
    Some([(count+1).min(1000) as f64,new_mean,new_var,if unusual{1.0}else{0.0}])
}

/// SAFETY: C supplies distinct writable four-double stack output.
#[no_mangle]
pub unsafe extern "C" fn netspeed_observe(count:i32,mean:f64,variance:f64,duration:i64,bytes:i64,out:*mut f64,len:usize)->bool {
    if out.is_null() || len!=4{return false;}
    let Some(result)=observe(count,mean,variance,duration,bytes) else{return false;};
    unsafe{core::ptr::copy_nonoverlapping(result.as_ptr(),out,4);}
    true
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]fn pacing_quiet_unknown_busy_and_rollback() {
        let mut s=[EMPTY;3];let mut now=0;
        for expected in [2000,2000,2000,3000,4000,6000,6000,6000] {
            let result=delay_ms(&mut s,2000,0.0,false,now).unwrap();
            assert_eq!(result,expected);now+=result;
        }
        assert_eq!(delay_ms(&mut s,2000,f64::NAN,false,now),Some(2000));
        assert_eq!(delay_ms(&mut s,2000,0.0,false,now+6000),Some(2000));
        assert_eq!(delay_ms(&mut s,2000,16_000.0,true,now+7000),Some(4000));
        assert_eq!(delay_ms(&mut s,2000,0.0,false,0),Some(2000));
        assert_eq!(delay_ms(&mut s,10000,0.0,false,30_001),Some(10000));
    }
    #[test]fn invalid_pacing_does_not_mutate() {
        let mut s=[0,0,0];assert_eq!(delay_ms(&mut s,2000,0.0,false,1000),None);assert_eq!(s,[0,0,0]);
        let mut s=[-1;3];assert_eq!(delay_ms(&mut s,0,0.0,false,1000),None);assert_eq!(s,[-1;3]);
    }
    #[test]fn learning_and_unusual_before_update() {
        let mut m=[0.0;4];
        for i in 0..12 {
            m=observe(m[0] as i32,m[1],m[2],3_600_000,3_000_000+i%3*1_000_000).unwrap();
            assert_eq!(m[3],0.0);
        }
        assert_eq!(observe(m[0] as i32,m[1],m[2],3_600_000,6_000_000).unwrap()[3],0.0);
        assert_eq!(observe(m[0] as i32,m[1],m[2],3_600_000,400_000_000).unwrap()[3],1.0);
        for _ in 0..30{m=observe(m[0] as i32,m[1],m[2],3_600_000,300_000_000).unwrap();}
        assert_eq!(observe(m[0] as i32,m[1],m[2],3_600_000,320_000_000).unwrap()[3],0.0);
    }
    #[test]fn rejects_damaged_model_and_counter() {
        for (n,m,v,d,b) in [(1,f64::NAN,0.0,600000,0),(1,1.0,-1.0,600000,0),(1001,1.0,0.0,600000,0),
            (0,0.0,0.0,599999,0),(0,0.0,0.0,600000,-1)] {assert!(observe(n,m,v,d,b).is_none());}
        assert_eq!(observe(1000,1.0,0.0,600000,0).unwrap()[0],1000.0);
    }
}

// Snapshot the existing app-owned fixed ring only while Home is visible.
// Output is one immutable numeric buffer: [raw peak, normalized down/up...].
// The ring itself remains caller-owned and is not touched by the native code.
const MAX_GRAPH:usize=512;
fn graph_snapshot(down:&[f64],up:&[f64],next:usize,count:usize,out:&mut [f64])->bool {
    let size=down.len();
    if size==0||size>MAX_GRAPH||up.len()!=size||next>=size||count>size||
        out.len()!=1+count*2{return false;}
    let oldest=if next>=count {next-count}else{size-(count-next)};
    let first=count.min(size-oldest);
    let second=count-first;
    // At most two contiguous spans, in chronological order. Avoid modulo
    // and repeated indexing for each point during both passes.
    let points=|| down[oldest..oldest+first].iter().zip(&up[oldest..oldest+first])
        .chain(down[..second].iter().zip(&up[..second]));
    let mut peak=0.0f64;
    for (&d,&u) in points() {
        if !d.is_finite()||!u.is_finite()||d<0.0||u<0.0{return false;}
        peak=peak.max(d).max(u);
    }
    // Publish only after every retained sample has been checked.
    out[0]=peak;
    let scale=peak.max(100_000.0);
    for ((&d,&u),pair) in points().zip(out[1..].chunks_exact_mut(2)) {
        pair[0]=(d/scale).clamp(0.0,1.0);
        pair[1]=(u/scale).clamp(0.0,1.0);
    }
    true
}

// SAFETY: bridge passes separate local arrays of checked size; no retained
// Java references and no Rust state on the service's background tick.
#[no_mangle]
pub unsafe extern "C" fn netspeed_graph(down:*const f64,up:*const f64,size:usize,next:usize,count:usize,out:*mut f64,m:usize)->bool{
    if down.is_null()||up.is_null()||out.is_null()||size==0||size>MAX_GRAPH||count>size||m!=1+count*2{return false;}
    graph_snapshot(unsafe{core::slice::from_raw_parts(down,size)},unsafe{core::slice::from_raw_parts(up,size)},
        next,count,unsafe{core::slice::from_raw_parts_mut(out,m)})
}
#[cfg(test)]
mod graph_tests{
    use super::*;
    fn graph_reference(down:&[f64],up:&[f64],next:usize,count:usize,out:&mut [f64])->bool {
        let size=down.len();
        if size==0||size>MAX_GRAPH||up.len()!=size||next>=size||count>size||
            out.len()!=1+count*2{return false;}
        let oldest=(next+size-count)%size;
        let mut peak=0.0f64;
        for i in 0..count {
            let at=(oldest+i)%size;
            if !down[at].is_finite()||!up[at].is_finite()||down[at]<0.0||up[at]<0.0{return false;}
            peak=peak.max(down[at]).max(up[at]);
        }
        out[0]=peak;
        let scale=peak.max(100_000.0);
        for i in 0..count {
            let at=(oldest+i)%size;
            out[1+2*i]=(down[at]/scale).clamp(0.0,1.0);
            out[2+2*i]=(up[at]/scale).clamp(0.0,1.0);
        }
        true
    }
    
        #[test]fn contiguous_graph_matches_modulo_reference(){
        for size in [1,2,3,7,31,64,512] {
            let down:Vec<f64>=(0..size).map(|i| ((i*7919)%999983) as f64).collect();
            let up:Vec<f64>=(0..size).map(|i| ((i*1543)%190001) as f64).collect();
            for next in 0..size {
                for count in 0..=size {
                    // Exhaust small rings; sample the largest ring's counts
                    // while still testing every wrap position and boundaries.
                    if size==512 && count%17!=0 && count!=size {continue;}
                    let mut expected=vec![-1.0;1+2*count];
                    let mut actual=expected.clone();
                    assert!(graph_reference(&down,&up,next,count,&mut expected));
                    assert!(graph_snapshot(&down,&up,next,count,&mut actual));
                    assert_eq!(actual,expected,"size={size} next={next} count={count}");
                }
            }
        }
    }
    #[test]fn wrapped_graph_rejects_invalid_retained_point_without_writes(){
        let down=[1000.0,f64::NAN,3000.0,4000.0];
        let up=[0.0;4];
        let mut out=[-1.0;7];
        assert!(!graph_snapshot(&down,&up,2,3,&mut out));
        assert_eq!(out,[-1.0;7]);
        // The invalid point is outside the retained chronological span.
        assert!(graph_snapshot(&down,&up,1,3,&mut out));
        let mut expected=[-1.0;7];
        assert!(graph_reference(&down,&up,1,3,&mut expected));
        assert_eq!(out,expected);
    }
    #[test]fn wrapped_ring_oldest_first_and_shared_scale(){
        let mut out=[0.0;7];assert!(graph_snapshot(&[100000.,200000.,300000.],&[0.,400000.,500000.],1,3,&mut out));
        assert_eq!(out,[500000.,0.4,0.8,0.6,1.0,0.2,0.0]);
    }
    #[test]fn partial_ring_empty_and_low_rate_floor(){
        let mut empty=[-1.0];assert!(graph_snapshot(&[0.,0.],&[0.,0.],0,0,&mut empty));assert_eq!(empty,[0.0]);
        let mut out=[0.;3];assert!(graph_snapshot(&[1000.,f64::NAN],&[500.,f64::NAN],1,1,&mut out));
        assert_eq!(out,[1000.,0.01,0.005]);
    }
    #[test]fn malformed_window_or_nonfinite_fails(){
        let mut out=[0.;3];assert!(!graph_snapshot(&[1.],&[1.],1,1,&mut out));
        assert!(!graph_snapshot(&[1.],&[],0,1,&mut out));
        assert!(!graph_snapshot(&[f64::INFINITY],&[1.],0,1,&mut out));
        assert!(!graph_snapshot(&[-1.],&[1.],0,1,&mut out));
        assert!(!graph_snapshot(&[0.;513],&[0.;513],0,1,&mut out));
    }
}

// Two actual live rates -> one packed semantic display key. The managed
// overlay caches these keys, so repeated rounded values allocate no strings.
// No JNI per direction and no retained native state, strings or Android views.
fn rounded_positive(x:f64)->u64{
    let floor=x as u64;
    floor + u64::from(x-floor as f64>=0.5)
}
fn display_code(bps:f64, bytes:bool)->Option<u32>{
    if !bps.is_finite(){return Some(0);}
    // Negative/corrupt or fantastically large values keep the Kotlin fallback.
    if !(0.0..=1e12).contains(&bps){return None;}
    let (value,tag)=if bytes{
        let kb=rounded_positive(bps/8000.0);
        if kb<1000{(kb,3)}else{
            let tenths=rounded_positive(bps/800000.0);
            if tenths<100{(tenths,5)}else{((tenths+5)/10,4)}
        }
    }else{
        let kb=rounded_positive(bps/1000.0);
        if kb<1000{(kb,1)}else{(rounded_positive(bps/1000000.0),2)}
    };
    if value>0x0fff_ffff{return None;}
    Some(((value as u32)<<3)|tag)
}
#[no_mangle]
pub extern "C" fn netspeed_display(down:f64,up:f64,bytes:bool)->i64{
    match (display_code(down,bytes),display_code(up,bytes)){
        (Some(d),Some(u))=>((d as i64)<<31)|u as i64,
        _=>-1
    }
}
#[cfg(test)]
mod display_tests{
    use super::*;
    #[test]fn exact_units_and_half_boundaries(){
        assert_eq!(display_code(499.99999999999994,false),Some(1));
        assert_eq!(display_code(500.,false),Some(9));
        assert_eq!(display_code(999_500.,false),Some(10));
        assert_eq!(display_code(7_996_000.,true),Some((10<<3)|5));
        assert_eq!(display_code(79_600_000.,true),Some((10<<3)|4));
        assert_eq!(display_code(f64::NAN,true),Some(0));
        assert_eq!(display_code(-1.,true),None);
        assert_eq!(netspeed_display(-1.,0.,false),-1);
        assert_eq!(netspeed_display(1000.,999500.,false),(9i64<<31)|10);
    }
    #[test]fn large_and_unknown_are_bounded(){
        assert!(display_code(1e12,true).is_some());
        assert!(display_code(1e12+1.,true).is_none());
        assert_eq!(display_code(f64::INFINITY,false),Some(0));
    }
}

// Combined live meter action: one invocation instead of per-tick pacing and
// display JNI. No stored native handles, polling, Android I/O or allocation.
fn tick_plan(state:&mut [i64;5],chosen:i64,down:f64,up:f64,bytes:bool,saver:bool,automatic:bool,now:i64)->bool{
    if !(1..=60_000).contains(&chosen)||now<0{return false;}
    let display=netspeed_display(down,up,bytes);
    if display<0{return false;}
    let mut pacing=[state[0],state[1],state[2]];
    let delay=if automatic{
        let bps=if down.is_finite()&&up.is_finite(){down+up}else{f64::NAN};
        let Some(value)=delay_ms(&mut pacing,chosen,bps,saver,now) else {return false;};value
    }else{
        pacing=[EMPTY;3];chosen
    };
    *state=[pacing[0],pacing[1],pacing[2],display,delay];
    true
}
/// SAFETY: C provides a separate writable five-element stack array.
#[no_mangle]
pub unsafe extern "C" fn netspeed_tick(state:*mut i64,len:usize,chosen:i64,down:f64,up:f64,bytes:bool,saver:bool,automatic:bool,now:i64)->bool{
    if state.is_null()||len!=5{return false;}
    tick_plan(unsafe{&mut *state.cast::<[i64;5]>()},chosen,down,up,bytes,saver,automatic,now)
}
#[cfg(test)]
mod tick_tests{
    use super::*;
    #[test]fn combined_matches_independent_state_and_manual_reset(){
        let mut a=[-1;5];let mut p=[-1;3];let mut now=0;
        for i in 0..600 {
            let down=if i%11==0{f64::NAN}else if i%17==0{100000.0}else{0.0};
            let up=0.0;let saver=i%19==0;
            assert!(tick_plan(&mut a,2000,down,up,i%4==0,saver,true,now));
            let delay=delay_ms(&mut p,2000,down,saver,now).unwrap();
            assert_eq!(&a[..3],&p);assert_eq!(a[3],netspeed_display(down,up,i%4==0));assert_eq!(a[4],delay);
            now+=delay;
        }
        assert!(tick_plan(&mut a,1000,0.0,0.0,false,true,false,now));
        assert_eq!(&a[..3],&[-1;3]);assert_eq!(a[4],1000);
        let saved=a;assert!(!tick_plan(&mut a,0,0.0,0.0,false,false,true,now));assert_eq!(saved,a);
        assert!(!tick_plan(&mut a,1000,-1.0,0.0,false,false,true,now));assert_eq!(saved,a);
    }

}

// Each row is [uid, wifi bytes, mobile bytes]. NetworkStats summaries
// already attribute VPN traffic. Never halve these or add a tunnel total.
// Compact in place to keep the no_std build allocation-free.
fn rank_usage(rows: &mut [[i64; 3]]) -> Option<usize> {
    if rows.len() > 8192 { return None; }
    // Discard irrelevant rows before sorting. Validate nonnegative UIDs
    // even when their counters are zero, preserving rejection semantics.
    let mut retained=0;
    for index in 0..rows.len() {
        let [uid,wifi,mobile]=rows[index];
        if uid<0 {continue;}
        if uid>i32::MAX as i64 || wifi<0 || mobile<0 {return None;}
        if wifi==0 && mobile==0 {continue;}
        rows[retained]=[uid,wifi,mobile];
        retained+=1;
    }
    let rows=&mut rows[..retained];
    rows.sort_unstable_by_key(|r| r[0]);
    let mut used = 0;
    for index in 0..rows.len() {
        let [uid, wifi, mobile] = rows[index];
        if used == 0 || rows[used-1][0] != uid {
            rows[used] = [uid, 0, 0];
            used += 1;
        }
        let slot = &mut rows[used-1];
        slot[1] = slot[1].checked_add(wifi)?;
        slot[2] = slot[2].checked_add(mobile)?;
        slot[1].checked_add(slot[2])?;
    }
    // Only five entries are returned. Partition in linear time instead of
    // sorting every aggregated UID by total; sort the selected prefix only.
    let key=|r:&[i64;3]|(core::cmp::Reverse(r[1]+r[2]),r[0]);
    let count=used.min(5);
    if used>count {rows[..used].select_nth_unstable_by_key(count,key);}
    rows[..count].sort_unstable_by_key(key);
    Some(count)
}

/// # Safety
/// JNI owns a private, writable copy of len aligned 64-bit counters.
#[no_mangle]
pub unsafe extern "C" fn netspeed_top_usage(data: *mut i64, len: usize) -> i32 {
    if data.is_null() || len > 3 * 8192 || len % 3 != 0 { return -1; }
    let rows = unsafe { core::slice::from_raw_parts_mut(data.cast::<[i64; 3]>(), len/3) };
    rank_usage(rows).map_or(-1, |count| (count * 3) as i32)
}

#[cfg(test)]
mod usage_tests {
    use super::*;
    #[test]
    fn ranks_across_states_and_transports_without_vpn_scaling() {
        let mut rows = [[11, 0, 60], [10, 100, 0], [11, 20, 0], [-4, 800, 0], [11, 0, 20], [9, 0, 0]];
        assert_eq!(rank_usage(&mut rows), Some(2));
        assert_eq!(&rows[..2], &[[10,100,0], [11,20,80]]);
        assert_eq!(rank_usage(&mut []), Some(0));
    }
    #[test]
    fn top_five_matches_full_reference_with_duplicate_uids_and_ties() {
        for count in [0,1,4,5,6,31,1024,8192] {
            let mut seed=31u64;
            let mut rows=Vec::new();
            let mut grouped=std::collections::BTreeMap::<i64,(i64,i64)>::new();
            for i in 0..count {
                seed=seed.wrapping_mul(6364136223846793005).wrapping_add(1);
                let uid=if i%17==0 {-4} else {((seed>>32)%997) as i64};
                let wifi=((seed>>16)%13) as i64;
                let mobile=(seed%13) as i64;
                rows.push([uid,wifi,mobile]);
                if uid>=0 && wifi+mobile>0 {
                    let entry=grouped.entry(uid).or_default();
                    entry.0+=wifi;entry.1+=mobile;
                }
            }
            let mut expected:Vec<_>=grouped.into_iter().map(|(uid,(w,m))|[uid,w,m]).collect();
            expected.sort_by_key(|r|(core::cmp::Reverse(r[1]+r[2]),r[0]));
            expected.truncate(5);
            assert_eq!(rank_usage(&mut rows),Some(expected.len()));
            assert_eq!(&rows[..expected.len()],expected.as_slice());
        }
        let mut ties=[[9,3,0],[8,0,3],[7,2,1],[6,3,0],[5,1,2],[4,3,0]];
        assert_eq!(rank_usage(&mut ties),Some(5));
        assert_eq!(ties.map(|r|r[0])[..5],[4,5,6,7,8]);
    }
    #[test]
    fn sparse_usage_discards_only_irrelevant_rows() {
        let mut rows=vec![[-1,-1,-1];8192];
        for i in (0..8192).step_by(7) {rows[i]=[i as i64,0,0];}
        rows[10]=[6,2,3];rows[13]=[6,5,0];rows[19]=[4,8,2];
        assert_eq!(rank_usage(&mut rows),Some(2));
        assert_eq!(&rows[..2],&[[4,8,2],[6,7,3]]);
        assert_eq!(rank_usage(&mut [[i32::MAX as i64+1,0,0]]),None);
        assert_eq!(rank_usage(&mut [[0,0,-1]]),None);
        assert_eq!(rank_usage(&mut [[-1,-1,-1],[0,0,0]]),Some(0));
    }
    #[test]
    fn bounds_and_rejects_invalid_snapshots() {
        let mut rows = [[1,1,0], [2,2,0], [3,3,0], [4,4,0], [5,5,0], [6,6,0]];
        assert_eq!(rank_usage(&mut rows), Some(5));
        assert_eq!(rows[0][0], 6);
        assert_eq!(rank_usage(&mut [[0,-1,0]]), None);
        assert_eq!(rank_usage(&mut [[0,i64::MAX,0], [0,1,0]]), None);
        assert_eq!(rank_usage(&mut [[0,i64::MAX,1]]), None);
    }
}


// Compact raw Android bucket counters in place, then reuse checked ranking.
// Read the complete input row before writing its shorter output row.
fn rank_raw_usage(data: &mut [i64]) -> Option<usize> {
    if data.len() % 4 != 0 || data.len() / 4 > 8192 { return None; }
    let count = data.len() / 4;
    let mut retained = 0;
    for i in 0..count {
        let at = i * 4;
        let (uid, rx, tx, route) = (data[at], data[at+1], data[at+2], data[at+3]);
        if rx < 0 || tx < 0 || !(0..=1).contains(&route) { return None; }
        let total = rx.checked_add(tx)?;
        // Validate even ignored buckets before skipping them. Do not copy
        // inactive rows into the compact prefix just to discard them later.
        if uid < 0 { continue; }
        if uid > i32::MAX as i64 { return None; }
        if total == 0 { continue; }
        let target = retained * 3;
        data[target] = uid;
        data[target+1] = if route == 0 { total } else { 0 };
        data[target+2] = if route == 1 { total } else { 0 };
        retained += 1;
    }
    // SAFETY: the compact prefix has retained contiguous aligned i64 triples.
    let rows = unsafe { core::slice::from_raw_parts_mut(data.as_mut_ptr().cast::<[i64; 3]>(), retained) };
    rank_usage(rows).map(|n| n * 3)
}

/// # Safety
/// data points to the JNI bridge's private writable, aligned len-i64 buffer.
#[no_mangle]
pub unsafe extern "C" fn netspeed_top_raw_usage(data: *mut i64, len: usize) -> i32 {
    if data.is_null() || !data.is_aligned() || len > 4 * 8192 || len % 4 != 0 { return -1; }
    let input = unsafe { core::slice::from_raw_parts_mut(data, len) };
    rank_raw_usage(input).map_or(-1, |n| n as i32)
}

#[cfg(test)]
mod raw_usage_tests {
    use super::*;
    #[test]
    fn compact_and_rank_without_overwriting_unread_rows() {
        let mut raw = [11,10,20,1,10,20,80,0,11,40,30,0,-4,1,8,0,8,0,0,1];
        assert_eq!(rank_raw_usage(&mut raw), Some(6));
        assert_eq!(&raw[..6], &[10,100,0,11,70,30]);
        assert_eq!(rank_raw_usage(&mut []), Some(0));
    }
    #[test]
    fn sparse_raw_buckets_match_unfiltered_reference() {
        for count in [0, 1, 5, 31, 8192] {
            let mut raw = Vec::new();
            let mut rows = Vec::new();
            for i in 0..count {
                let uid = if i % 3 == 0 { -1 } else { (i % 17) as i64 };
                let rx = if i % 11 == 0 { 7 } else { 0 };
                let tx = if i % 13 == 0 { 5 } else { 0 };
                let route = (i % 2) as i64;
                raw.extend_from_slice(&[uid, rx, tx, route]);
                rows.push([uid, if route == 0 { rx + tx } else { 0 },
                    if route == 1 { rx + tx } else { 0 }]);
            }
            let expected = rank_usage(&mut rows).unwrap();
            assert_eq!(rank_raw_usage(&mut raw), Some(expected * 3));
            for (i, row) in rows[..expected].iter().enumerate() {
                assert_eq!(&raw[i * 3..i * 3 + 3], row);
            }
        }
        assert_eq!(rank_raw_usage(&mut [i32::MAX as i64 + 1, 0, 0, 0]), None);
        assert_eq!(rank_raw_usage(&mut [-1, i64::MAX, 1, 1]), None);
        assert_eq!(rank_raw_usage(&mut [-1, 0, 0, 2]), None);
    }
    #[test]
    fn reject_invalid_bucket_even_for_ignored_uid() {
        for mut raw in [[1,-1,0,0],[1,0,-1,1],[-4,i64::MAX,1,0],[1,2,3,2]] {
            assert_eq!(rank_raw_usage(&mut raw), None);
        }
        assert_eq!(rank_raw_usage(&mut [1,2,3]), None);
        assert_eq!(rank_raw_usage(&mut [1,i64::MAX,0,0,1,1,0,1]), None);
    }
}
