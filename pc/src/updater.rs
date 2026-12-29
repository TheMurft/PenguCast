use crate::win::*;
use std::{fs,path::{Path,PathBuf},process::Command,sync::{Arc,Mutex},thread,time::{Duration,SystemTime,UNIX_EPOCH}};
pub const VERSION:&str="1.0.0";
const BASE:&str="https://raw.githubusercontent.com/TheMurft/PenguCast/main";
#[derive(Clone,Debug)]
pub enum State {Checking,Current,Ready(PathBuf,String,String),Error(String)}
pub type Shared=Arc<Mutex<State>>;
#[link(name="urlmon")] extern "system" {
 fn URLDownloadToFileW(caller:P,url:*const u16,file:*const u16,reserved:u32,callback:P)->i32;
}
#[link(name="ole32")] extern "system" {
 fn CoInitializeEx(reserved:P,mode:u32)->i32;
 fn CoUninitialize();
}
#[link(name="bcrypt")] extern "system" {
 fn BCryptOpenAlgorithmProvider(out:*mut H,alg:*const u16,implementation:*const u16,flags:u32)->i32;
 fn BCryptHash(alg:H,secret:P,secret_len:u32,input:*const u8,len:u32,output:*mut u8,out_len:u32)->i32;
 fn BCryptCloseAlgorithmProvider(alg:H,flags:u32)->i32;
}
#[link(name="kernel32")] extern "system" {fn OpenProcess(access:u32,inherit:i32,pid:u32)->H;}
fn folder()->PathBuf {
 PathBuf::from(std::env::var_os("LOCALAPPDATA").unwrap_or_else(||std::env::temp_dir().into_os_string())).join("PenguCast").join("updates")
}
fn stamp()->u128 {SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_nanos()}
fn download(url:&str,path:&Path)->Result<(),String> {unsafe {
 let init=CoInitializeEx(std::ptr::null_mut(),0);
 let hr=URLDownloadToFileW(0 as P,wide(url).as_ptr(),wide(&path.to_string_lossy()).as_ptr(),0,std::ptr::null_mut());
 if init>=0 {CoUninitialize();}
 if hr<0 {Err("No se pudo descargar la actualización".into())}else{Ok(())}
}}
fn hash(path:&Path)->Result<String,String> {
 let meta=fs::metadata(path).map_err(|e|e.to_string())?;
 if meta.len()>32*1024*1024 {return Err("Archivo demasiado grande".into())}
 let bytes=fs::read(path).map_err(|e|e.to_string())?;
 if !bytes.starts_with(b"MZ") {return Err("El archivo no es un ejecutable de Windows".into())}
 unsafe {
 let mut alg=0;let mut digest=[0u8;32];
 if BCryptOpenAlgorithmProvider(&mut alg,wide("SHA256").as_ptr(),std::ptr::null(),0)<0 {return Err("No se pudo verificar SHA-256".into())}
 let result=BCryptHash(alg,std::ptr::null_mut(),0,bytes.as_ptr(),bytes.len() as u32,digest.as_mut_ptr(),32);
 BCryptCloseAlgorithmProvider(alg,0);
 if result<0 {return Err("No se pudo verificar SHA-256".into())}
 Ok(digest.iter().map(|b|format!("{b:02x}")).collect())
 }
}
// Metadata is a flat JSON object of string values. Reject escapes and duplicate keys.
fn field(json:&str,key:&str)->Option<String> {
 let mut s=json.trim().strip_prefix('{')?;let mut found=None;
 loop {
  s=s.trim_start();if s.starts_with('}') {return if s[1..].trim().is_empty(){found}else{None}}
  s=s.strip_prefix('"')?;let end=s.find('"')?;let k=&s[..end];
  if k.contains('\\') {return None} s=s[end+1..].trim_start().strip_prefix(':')?.trim_start().strip_prefix('"')?;
  let end=s.find('"')?;let v=&s[..end];if v.contains('\\') {return None}
  if k==key {if found.is_some(){return None}found=Some(v.to_owned());}
  s=s[end+1..].trim_start();if s.starts_with('}') {continue}
  s=s.strip_prefix(',')?;
 }
}
fn version(s:&str)->Option<(u32,u32,u32)> {
 let mut p=s.split('.');let a=p.next()?.parse().ok()?;let b=p.next()?.parse().ok()?;let c=p.next()?.parse().ok()?;
 if p.next().is_some(){return None}Some((a,b,c))
}
fn check()->Result<State,String> {
 let dir=folder();fs::create_dir_all(&dir).map_err(|e|e.to_string())?;
 let id=stamp();let manifest=dir.join(format!("manifest-{id}.json"));
 let result=(|| {
  download(&format!("{BASE}/PenguCast-pc-version.json?t={id}"),&manifest)?;
  if fs::metadata(&manifest).map_err(|e|e.to_string())?.len()>8192 {return Err("Manifiesto demasiado grande".into())}
  let json=fs::read_to_string(&manifest).map_err(|e|e.to_string())?;
  let remote=field(&json,"PenguCast-pc-version").ok_or("Versión inválida")?;
  let latest=version(&remote).ok_or("Versión inválida")?;
  if latest<=version(VERSION).unwrap() {return Ok(State::Current)}
  let sha=field(&json,"sha256").ok_or("Falta SHA-256")?.to_ascii_lowercase();
  if sha.len()!=64||!sha.bytes().all(|b|b.is_ascii_hexdigit()) {return Err("SHA-256 inválido".into())}
  let staged=dir.join(format!("PenguCast-{id}.exe"));
  let result=(|| {
   download(&format!("{BASE}/releases/PenguCast.exe?sha={sha}"),&staged)?;
   if hash(&staged)?!=sha {return Err("La descarga no coincide con SHA-256".into())}
   Ok(State::Ready(staged.clone(),remote,sha))
  })();
  if result.is_err(){let _=fs::remove_file(staged);} result
 })();
 let _=fs::remove_file(manifest);result
}
pub fn start()->Shared {
 let state=Arc::new(Mutex::new(State::Checking));let s=state.clone();
 thread::spawn(move||{let result=check().unwrap_or_else(State::Error);*s.lock().unwrap()=result;});state
}
pub fn launch(staged:&Path,sha:&str)->Result<(),String> {
 if hash(staged)?!=sha {return Err("La descarga cambió".into())}
 let target=std::env::current_exe().map_err(|e|e.to_string())?;
 let helper=folder().join(format!("updater-{}.exe",stamp()));
 fs::copy(&target,&helper).map_err(|e|e.to_string())?;
 Command::new(&helper).arg("--apply-update").arg(std::process::id().to_string())
  .arg(&target).arg(staged).arg(sha).spawn().map_err(|e|e.to_string())?;
 Ok(())
}
pub fn apply_if_requested()->bool {
 let args:Vec<_>=std::env::args_os().collect();
 if args.get(1).and_then(|x|x.to_str())!=Some("--apply-update"){return false}
 let result=(||->Result<(),String>{
  if args.len()!=6 {return Err("Argumentos inválidos".into())}
  let pid=args[2].to_string_lossy().parse::<u32>().map_err(|_|"Proceso inválido")?;
  let target=PathBuf::from(&args[3]);let staged=PathBuf::from(&args[4]);
  let sha=args[5].to_string_lossy();
  unsafe {let p=OpenProcess(0x100000,0,pid);if p!=0 {
   let wait=WaitForSingleObject(p,30000);CloseHandle(p);if wait!=0 {return Err("La aplicación sigue abierta".into())}
  }}
  if hash(&staged)?!=sha {return Err("SHA-256 incorrecto".into())}
  let new=target.with_extension("pengucast-new");let backup=target.with_extension("pengucast-backup");
  fs::copy(&staged,&new).map_err(|e|format!("No se pudo escribir junto al ejecutable: {e}"))?;
  if hash(&new)?!=sha {let _=fs::remove_file(&new);return Err("Copia dañada".into())}
  let _=fs::remove_file(&backup);
  let mut renamed=false;
  for _ in 0..20 {if fs::rename(&target,&backup).is_ok(){renamed=true;break}thread::sleep(Duration::from_millis(150));}
  if !renamed {let _=fs::remove_file(&new);return Err("No se pudo reemplazar el ejecutable".into())}
  if let Err(e)=fs::rename(&new,&target) {let _=fs::rename(&backup,&target);return Err(e.to_string())}
  if let Err(e)=Command::new(&target).spawn() {
   let _=fs::remove_file(&target);let _=fs::rename(&backup,&target);return Err(e.to_string())
  }
  let _=fs::remove_file(backup);let _=fs::remove_file(staged);Ok(())
 })();
 if let Err(e)=result {unsafe {MessageBoxW(0,wide(&format!("No se pudo completar la actualización. {e}")).as_ptr(),wide("PenguCast").as_ptr(),0x10);}}
 true
}
#[cfg(test)] mod tests {
 use super::*;
 #[test] fn parses_versions_and_metadata() {
  assert!(version("1.10.0")>version("1.9.9"));
  assert!(version("1.0").is_none());
  assert_eq!(field(r#"{"PenguCast-pc-version":"1.0.0","sha256":"abc"}"#,"PenguCast-pc-version").as_deref(),Some("1.0.0"));
  assert!(field(r#"{"x":"1","x":"2"}"#,"x").is_none());
 }
}
