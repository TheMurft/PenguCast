use crate::{audio,win::*};
use std::{fs,ptr,path::PathBuf,process::Command,sync::{Arc,Mutex},thread,time::{SystemTime,UNIX_EPOCH},os::windows::process::CommandExt};

const URL:&str="https://download.vb-audio.com/Download_CABLE/VBCABLE_Driver_Pack46.zip";
const SHA256:&str="bc44e8974191a5a2427d6c979e2dab08dbb09925f3f435dfa2f0ba3e45b6eb90";
#[link(name="advapi32")] extern "system" {
 fn RegOpenKeyExW(key:H,sub:*const u16,options:u32,access:u32,out:*mut H)->i32;
 fn RegCloseKey(key:H)->i32;
}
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
#[repr(C)] struct ExecuteInfo {
 size:u32,mask:u32,hwnd:H,verb:*const u16,file:*const u16,params:*const u16,dir:*const u16,
 show:i32,instance:H,idlist:P,cls:*const u16,clskey:H,hotkey:u32,icon:H,process:H,
}
#[link(name="shell32")] extern "system" {fn ShellExecuteExW(info:*mut ExecuteInfo)->i32;}
#[link(name="kernel32")] extern "system" {fn GetExitCodeProcess(process:H,code:*mut u32)->i32;}

pub fn endpoint_present()->bool {
 audio::devices().iter().any(|(_,n)|n.to_lowercase().starts_with("cable input"))
}
pub fn installed()->bool {
 if endpoint_present(){return true}
 unsafe {let mut h=0;let r=RegOpenKeyExW(0x80000002u32 as i32 as H,
 wide("SYSTEM\\CurrentControlSet\\Services\\VBAudioVACMME").as_ptr(),0,0x20019,&mut h);
 if r==0 {RegCloseKey(h);true}else{false}}
}
#[derive(Clone)] pub enum State {Idle,Working(String),Done(Result<String,String>)}
pub fn state()->Arc<Mutex<State>> {Arc::new(Mutex::new(State::Idle))}
pub fn start(state:Arc<Mutex<State>>,remove:bool) {
 *state.lock().unwrap()=State::Working("Descargando VB-CABLE…".into());
 thread::spawn(move||{let result=install(&state,remove);*state.lock().unwrap()=State::Done(result);});
}
fn verify(bytes:&[u8])->bool {unsafe {
 if bytes.len()>8*1024*1024{return false}
 let mut alg=0;
 if BCryptOpenAlgorithmProvider(&mut alg,wide("SHA256").as_ptr(),ptr::null(),0)<0{return false}
 let mut hash=[0u8;32];
 let status=BCryptHash(alg,ptr::null_mut(),0,bytes.as_ptr(),bytes.len() as u32,hash.as_mut_ptr(),32);
 BCryptCloseAlgorithmProvider(alg,0);
 status>=0 && hash.iter().map(|b|format!("{b:02x}")).collect::<String>()==SHA256
}}
fn install(state:&Arc<Mutex<State>>,remove:bool)->Result<String,String> {
 if installed()!=remove {return Err(if remove {"VB-CABLE no está instalado."}else{"VB-CABLE ya está instalado."}.into())}
 let stamp=SystemTime::now().duration_since(UNIX_EPOCH).map_err(|e|e.to_string())?.as_nanos();
 let dir=std::env::temp_dir().join(format!("PenguCast-VBCable-{}-{stamp}",std::process::id()));
 fs::create_dir(&dir).map_err(|e|format!("No se pudo crear la carpeta temporal: {e}"))?;
 let result=(|| {
 let zip=dir.join("driver.zip");
 unsafe {
 let init=CoInitializeEx(ptr::null_mut(),0);
 let hr=URLDownloadToFileW(ptr::null_mut(),wide(URL).as_ptr(),wide(&zip.to_string_lossy()).as_ptr(),0,ptr::null_mut());
 if init>=0 {CoUninitialize();}
 if hr<0{return Err("No se pudo descargar VB-CABLE desde VB-Audio.".into())}
 }
 let meta=fs::metadata(&zip).map_err(|e|e.to_string())?;
 if meta.len()>8*1024*1024{return Err("El archivo descargado es demasiado grande.".into())}
 let bytes=fs::read(&zip).map_err(|e|e.to_string())?;
 if !verify(&bytes){return Err("La descarga no coincide con la versión verificada. No se ejecutó.".into())}
 *state.lock().unwrap()=State::Working("Preparando el instalador…".into());
 let root=PathBuf::from(std::env::var_os("SystemRoot").unwrap_or_else(||"C:\\Windows".into()));
 let status=Command::new(root.join("System32/tar.exe")).arg("-xf").arg(&zip).arg("-C").arg(&dir)
 .creation_flags(0x08000000).status().map_err(|e|format!("No se pudo extraer el paquete: {e}"))?;
 if !status.success(){return Err("No se pudo extraer el paquete de VB-CABLE.".into())}
 let setup=dir.join("VBCABLE_Setup_x64.exe");
 if !setup.is_file(){return Err("No se encontró el instalador de VB-CABLE.".into())}
 if installed()!=remove {return Err("El estado de VB-CABLE cambió. Actualiza los dispositivos.".into())}
 *state.lock().unwrap()=State::Working("Esperando al instalador de VB-CABLE…".into());
 unsafe {
 let file=wide(&setup.to_string_lossy());let verb=wide("runas");let cwd=wide(&dir.to_string_lossy());
 let mut info:ExecuteInfo=std::mem::zeroed();info.size=std::mem::size_of::<ExecuteInfo>() as u32;
 info.mask=0x40|0x100;info.verb=verb.as_ptr();info.file=file.as_ptr();info.dir=cwd.as_ptr();info.show=1;
 if ShellExecuteExW(&mut info)==0 || info.process==0{return Err("Se canceló o no se pudo abrir el instalador.".into())}
 WaitForSingleObject(info.process,0xffffffff);let mut code=0;GetExitCodeProcess(info.process,&mut code);CloseHandle(info.process);
 if code!=0 && !installed(){return Err(format!("El instalador terminó con el código {code}."))}
 }
 Ok(if remove {"El instalador se cerró. Si elegiste Remove Driver, reinicia Windows para completar la desinstalación.".into()}
 else if endpoint_present(){"VB-CABLE está disponible.".into()}else{"El instalador terminó. Reinicia Windows si el dispositivo aún no aparece.".into()})
 })();
 let _=fs::remove_dir_all(&dir);
 result
}
#[cfg(test)] mod tests {
 use super::*;
 #[test] fn rejects_modified_archive(){assert!(!verify(b"not the driver"));}
 #[test] fn accepts_official_archive_when_provided(){
  if let Some(path)=std::env::var_os("PENGUCAST_TEST_VBCABLE_ZIP") {
   assert!(verify(&fs::read(path).unwrap()));
  }
 }
}
