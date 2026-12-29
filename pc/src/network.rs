use crate::{audio,resample::Resampler};
use std::{io::{self,BufRead,BufReader,Read,Write},net::{IpAddr,SocketAddr,TcpStream},sync::{Arc,Mutex,atomic::{AtomicBool,AtomicU64,Ordering}},thread,time::{Duration,Instant}};
pub struct Shared {generation:AtomicU64,pub healthy:AtomicBool,pub status:Mutex<String>}
impl Shared {
 pub fn new()->Arc<Self> {Arc::new(Self{generation:AtomicU64::new(0),healthy:AtomicBool::new(false),status:Mutex::new("Desconectado".into())})}
 pub fn stop(&self) {self.generation.fetch_add(1,Ordering::SeqCst);self.healthy.store(false,Ordering::SeqCst);*self.status.lock().unwrap()="Desconectado".into();}
 pub fn start(self:&Arc<Self>,addr:SocketAddr,device:String) {
 self.stop();let gen=self.generation.load(Ordering::SeqCst);let s=self.clone();
 *self.status.lock().unwrap()="Conectando…".into();thread::spawn(move||worker(s,gen,addr,device));
 }
 fn running(&self,g:u64)->bool {self.generation.load(Ordering::SeqCst)==g}
}
pub fn address(ip:&str,port:&str)->Result<SocketAddr,String> {
 let ip:IpAddr=ip.trim().parse().map_err(|_|"Escribe la IP local del celular")?;
 match ip {IpAddr::V4(v) if v.is_private()||v.is_loopback()||v.is_link_local()=>(),_=>return Err("Usa una IP local IPv4".into())}
 let port:u16=port.trim().parse().map_err(|_|"Puerto inválido")?;if port==0{return Err("Puerto inválido".into())}
 Ok(SocketAddr::new(ip,port))
}
fn request(addr:SocketAddr,path:&str)->Result<BufReader<TcpStream>,String> {
 let mut sock=TcpStream::connect_timeout(&addr,Duration::from_secs(2)).map_err(|e|e.to_string())?;
 sock.set_read_timeout(Some(Duration::from_secs(3))).ok();sock.set_write_timeout(Some(Duration::from_secs(2))).ok();
 sock.set_nodelay(true).ok();
 let req=format!("GET {} HTTP/1.1\r\nHost: {}\r\nConnection: close\r\n\r\n",path,addr);
 sock.write_all(req.as_bytes()).map_err(|e|e.to_string())?;
 let mut r=BufReader::new(sock);let mut line=String::new();
 r.read_line(&mut line).map_err(|e|e.to_string())?;
 if !line.starts_with("HTTP/1.1 200 ")&&!line.starts_with("HTTP/1.0 200 "){return Err("Micrófono desactivado o no disponible".into())}
 for _ in 0..64 {line.clear();r.read_line(&mut line).map_err(|e|e.to_string())?;if line=="\r\n"{return Ok(r)}}
 Err("Respuesta HTTP inválida".into())
}
fn worker(s:Arc<Shared>,g:u64,addr:SocketAddr,device:String) {
 let mut retry=Duration::from_millis(300);
 while s.running(g) {
 let result=(||->Result<(),String>{
 let id=audio::devices().into_iter().find(|(_,n)|*n==device).map(|(id,_)|id)
 .ok_or("La salida virtual no está disponible")?;
 let r=request(addr,"/audio-info")?;let mut text=String::new();
 r.take(32).read_to_string(&mut text).map_err(|e|e.to_string())?;
 let rate:u32=text.trim().parse().map_err(|_|"Respuesta inválida")?;
 if ![16000,44100,48000].contains(&rate){return Err("Micrófono apagado en el celular".into())}
 let mut r=request(addr,"/audio")?;
 r.get_ref().set_read_timeout(Some(Duration::from_millis(250))).ok();
 // Prefer the capture rate. Avoid an unnecessary conversion in the normal
 // path, and only convert if the virtual device rejects that format.
 let (mut out,mut converter)=match audio::Output::new(id,rate) {
  Ok(out)=>(out,None),
  Err(_) if rate!=audio::RATE =>(audio::Output::new(id,audio::RATE)?,Some(Resampler::new(rate))),
  Err(e)=>return Err(e),
 };
 if !s.running(g){return Ok(())}
 let output_rate=if converter.is_some(){audio::RATE}else{rate};
 *s.status.lock().unwrap()=format!("En directo · {output_rate} Hz / 16 bits");
 s.healthy.store(true,Ordering::SeqCst);
 let mut buf=vec![0u8;(rate as usize/audio::BLOCKS_PER_SECOND)*2];let mut filled=0;
 let mut converted=Vec::with_capacity((audio::RATE as usize/audio::BLOCKS_PER_SECOND)*2);
 let mut last_data=Instant::now();
 while s.running(g) {
 match r.read(&mut buf[filled..]) {
 Ok(0)=>return Err("El celular cerró la transmisión".into()),
 Ok(n)=>{filled+=n;last_data=Instant::now();},
 Err(e) if matches!(e.kind(),io::ErrorKind::WouldBlock|io::ErrorKind::TimedOut|io::ErrorKind::Interrupted)=>{
 if last_data.elapsed()>Duration::from_secs(2){return Err("La conexión dejó de enviar audio".into())}continue
 },
 Err(e)=>return Err(e.to_string()),
 }
 if filled==buf.len() {
 filled=0;
 if let Some(ref mut converter)=converter {
  converter.push(&buf);
  while let Some(block)=converter.block() {
   converted.extend_from_slice(&block);
   let size=(audio::RATE as usize/audio::BLOCKS_PER_SECOND)*2;
   if converted.len()==size {
    out.write(&converted,||s.running(g))?;
    converted.clear();
   }
  }
 } else {
  out.write(&buf,||s.running(g))?;
 }
 retry=Duration::from_millis(300);
 }
 }
 Ok(())})();
 if s.running(g) {s.healthy.store(false,Ordering::SeqCst);if let Err(e)=result {*s.status.lock().unwrap()=format!("Reconectando · {e}");}
 let until=Instant::now()+retry;while s.running(g)&&Instant::now()<until {thread::sleep(Duration::from_millis(50));}
 retry=(retry*2).min(Duration::from_secs(2));}
 }
}
#[cfg(test)] mod tests {
 use super::*;
 #[test] fn reads_pcm_from_phone() {
  let listener=std::net::TcpListener::bind("127.0.0.1:0").unwrap();
  let addr=listener.local_addr().unwrap();
  let server=thread::spawn(move||{
   for _ in 0..2 {
    let (mut stream,_)=listener.accept().unwrap();let mut buf=Vec::new();
    while !buf.ends_with(b"\r\n\r\n") && buf.len()<1024 {let mut b=[0];stream.read_exact(&mut b).unwrap();buf.push(b[0]);}
    let req=String::from_utf8_lossy(&buf);
    let body:Vec<u8>=if req.starts_with("GET /audio-info ") {b"48000".to_vec()}else{vec![1,0,2,0]};
    write!(stream,"HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",body.len()).unwrap();
    stream.write_all(&body).unwrap();
   }
  });
  let mut rate=String::new();request(addr,"/audio-info").unwrap().read_to_string(&mut rate).unwrap();
  assert_eq!(rate,"48000");
  let mut pcm=Vec::new();request(addr,"/audio").unwrap().read_to_end(&mut pcm).unwrap();
  assert_eq!(pcm,vec![1,0,2,0]);server.join().unwrap();
 }
}
