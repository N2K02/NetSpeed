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
