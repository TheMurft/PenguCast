
#![allow(non_snake_case)]
use std::{ptr,thread,time::{Duration,Instant}};
type H=isize;
#[repr(C)] struct Caps {mid:u16,pid:u16,version:u32,name:[u16;32],formats:u32,channels:u16,res:u16,support:u32}
#[repr(C,packed(2))] struct Format {tag:u16,channels:u16,rate:u32,bytes:u32,align:u16,bits:u16,extra:u16}
#[repr(C)] struct Header {data:*mut u8,len:u32,recorded:u32,user:usize,flags:u32,loops:u32,next:*mut Header,reserved:usize}
#[link(name="winmm")] extern "system" {
fn waveOutGetNumDevs()->u32;
fn waveOutGetDevCapsW(id:usize,caps:*mut Caps,size:u32)->u32;
fn waveOutOpen(out:*mut H,id:u32,fmt:*const Format,cb:usize,inst:usize,flags:u32)->u32;
fn waveOutPrepareHeader(out:H,h:*mut Header,size:u32)->u32;
fn waveOutUnprepareHeader(out:H,h:*mut Header,size:u32)->u32;
fn waveOutWrite(out:H,h:*mut Header,size:u32)->u32;
fn waveOutReset(out:H)->u32;
fn waveOutClose(out:H)->u32;
}
pub fn devices()->Vec<(u32,String)> {
 unsafe {let mut v=Vec::new();for i in 0..waveOutGetNumDevs() {let mut c:Caps=std::mem::zeroed();if waveOutGetDevCapsW(i as usize,&mut c,std::mem::size_of::<Caps>() as u32)==0 {let n=c.name.iter().position(|x|*x==0).unwrap_or(32);v.push((i,String::from_utf16_lossy(&c.name[..n])));}}v}
}
pub fn virtual_output(name:&str)->bool {
 let s=name.to_lowercase(); s.contains("cable input") || s.contains("virtual cable") || s.contains("virtual audio") || s.contains("voicemeeter") || s.contains("cable-a input") || s.contains("cable-b input")
}
pub struct Output {handle:H, buffers:Vec<(Vec<u8>,Box<Header>)>, index:usize}
pub const RATE:u32=44100;
pub const BLOCK_SAMPLES:usize=441;
pub const BLOCKS_PER_SECOND:usize=50;
impl Output {
 pub fn new(id:u32,rate:u32)->Result<Self,String> {unsafe {
 let f=Format{tag:1,channels:1,rate,bytes:rate*2,align:2,bits:16,extra:0};let mut h=0;
 if waveOutOpen(&mut h,id,&f,0,0,0)!=0{return Err("No se pudo abrir la salida de audio".into())}
 let mut o=Self{handle:h,buffers:Vec::new(),index:0};
 let size=(rate as usize / BLOCKS_PER_SECOND)*2;
 for _ in 0..4 {let mut data=vec![0u8;size];let mut hdr=Box::new(Header{data:data.as_mut_ptr(),len:size as u32,recorded:0,user:0,flags:0,loops:0,next:ptr::null_mut(),reserved:0});
 if waveOutPrepareHeader(h,&mut *hdr,std::mem::size_of::<Header>() as u32)!=0{return Err("No se pudo preparar el audio".into())}
 o.buffers.push((data,hdr));} Ok(o)
 }}
 pub fn write(&mut self,bytes:&[u8],running:impl Fn()->bool)->Result<(),String> {
 unsafe {let (buf,h)=&mut self.buffers[self.index];
 let since=Instant::now();
 while ptr::read_volatile(&h.flags)&0x10!=0 && ptr::read_volatile(&h.flags)&1==0 {
 if !running(){return Err("Detenido".into())}
 if since.elapsed()>Duration::from_secs(1){return Err("La salida de audio dejó de responder".into())}
 thread::sleep(Duration::from_millis(1));}
 let n=bytes.len().min(buf.len());buf[..n].copy_from_slice(&bytes[..n]);h.len=n as u32;
 if waveOutWrite(self.handle,&mut **h,std::mem::size_of::<Header>() as u32)!=0{return Err("Error de salida de audio".into())}
 self.index=(self.index+1)%self.buffers.len();Ok(())}
 }
}
impl Drop for Output {fn drop(&mut self){unsafe {waveOutReset(self.handle);for (_,h) in &mut self.buffers {waveOutUnprepareHeader(self.handle,&mut **h,std::mem::size_of::<Header>() as u32);}waveOutClose(self.handle);}}}
