use crate::audio::{RATE,BLOCK_SAMPLES};
use std::{collections::VecDeque,f64::consts::PI};
const TAPS:usize=32;
const PHASES:usize=256;
// Streaming, windowed-sinc conversion. The history is retained across packets.
pub struct Resampler {
 input_rate:u32,phase:u64,history:Vec<i16>,kernel:Vec<[f64;TAPS]>,
 pending:VecDeque<i16>,started:bool,
}
impl Resampler {
 pub fn new(input_rate:u32)->Self {
 let mut kernel=Vec::new();
 if input_rate!=RATE {
 let cutoff=(RATE as f64/input_rate as f64).min(1.0)*0.94;
 for phase in 0..PHASES {
 let fraction=phase as f64/PHASES as f64;let mut row=[0.0;TAPS];let mut sum=0.0;
 for (i,v) in row.iter_mut().enumerate() {
 let x=i as f64-15.0-fraction;
 let sinc=if x.abs()<1e-12 {cutoff} else {(PI*cutoff*x).sin()/(PI*x)};
 let window=0.42-0.5*(2.0*PI*i as f64/(TAPS-1) as f64).cos()+0.08*(4.0*PI*i as f64/(TAPS-1) as f64).cos();
 *v=sinc*window;sum+=*v;
 }
 for v in &mut row {*v/=sum;}kernel.push(row);
 }}
 Self{input_rate,phase:15*RATE as u64,history:Vec::new(),kernel,pending:VecDeque::new(),started:false}
 }
 pub fn push(&mut self,pcm:&[u8]) {
 let samples=pcm.chunks_exact(2).map(|b|i16::from_le_bytes([b[0],b[1]]));
 if self.input_rate==RATE {self.pending.extend(samples);return}
 if !self.started {
 if let Some(first)=pcm.get(..2) {self.history.extend(std::iter::repeat(i16::from_le_bytes([first[0],first[1]])).take(15));self.started=true;}
 }
 self.history.extend(samples);
 loop {
 let i=(self.phase/RATE as u64) as usize;
 if i<15 || i+16>=self.history.len(){break}
 let phase=((self.phase%RATE as u64)*PHASES as u64/RATE as u64) as usize;
 let mut value=0.0;
 for (sample,weight) in self.history[i-15..i+17].iter().zip(self.kernel[phase].iter()) {value+=*sample as f64*weight;}
 self.pending.push_back(value.round().clamp(i16::MIN as f64,i16::MAX as f64) as i16);
 self.phase+=self.input_rate as u64;
 }
 let consumed=((self.phase/RATE as u64) as usize).saturating_sub(15).min(self.history.len());
 self.history.drain(..consumed);self.phase-=consumed as u64*RATE as u64;
 }
 pub fn block(&mut self)->Option<[u8;BLOCK_SAMPLES*2]> {
 if self.pending.len()<BLOCK_SAMPLES{return None}
 let mut out=[0u8;BLOCK_SAMPLES*2];
 for pair in out.chunks_exact_mut(2) {pair.copy_from_slice(&self.pending.pop_front().unwrap().to_le_bytes());}
 Some(out)
 }
}
#[cfg(test)] mod tests {
 use super::*;
 #[test] fn preserves_rate_and_dc() {
 for rate in [16000,44100,48000] {
 let mut r=Resampler::new(rate);let packet=vec![0x10u8,0x27].repeat(rate as usize/100);let mut blocks=0;
 for _ in 0..100 {r.push(&packet);while let Some(b)=r.block(){blocks+=1;assert!((i16::from_le_bytes([b[0],b[1]]) as i32-10000).abs()<=1);}}
 assert!((98..=100).contains(&blocks),"{rate}: {blocks}");
 }
 }
}
