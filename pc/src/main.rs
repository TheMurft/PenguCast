#![windows_subsystem="windows"]
#![allow(static_mut_refs)]
mod win; mod audio; mod network; mod vbcable; mod resample; mod updater;
use win::*;
use std::{ptr,mem,fs,env,path::PathBuf,sync::{Arc,Mutex,atomic::Ordering},time::{Duration,Instant}};
const BG:u32=0x171a22;
const PANEL:u32=0x242835;
const EDGE:u32=0x363c4b;
const FIELD:u32=0x191d27;
const FG:u32=0xf2f3f5;
const MUTED:u32=0xaeb6c7;
const ACCENT:u32=0x5865f2;
fn color(v:u32)->u32 {((v&255)<<16)|(v&0xff00)|((v>>16)&255)}
struct App {
 stream:Arc<network::Shared>, install:Arc<Mutex<vbcable::State>>, last_scan:Instant,
 live:bool, hidden:bool, healthy:bool, ip:H, port:H, device:H, button:H,
 install_button:H, uninstall_button:H, hide_button:H, status:H, brush:H, field_brush:H,
 icon:H, font:H, outputs:Vec<(u32,String)>, active_device:Option<String>,
 update:updater::Shared, update_label:H, update_button:H, last_update:Instant,
}
static mut APP:Option<App>=None;
unsafe fn control(parent:H,cls:&str,title:&str,style:u32,x:i32,y:i32,w:i32,h:i32,id:i32,font:H)->H {
 let c=CreateWindowExW(0,wide(cls).as_ptr(),wide(title).as_ptr(),0x50000000|style,x,y,w,h,parent,id as H,GetModuleHandleW(ptr::null()),ptr::null_mut());
 SendMessageW(c,0x30,font as usize,1);c
}
fn config()->PathBuf {let mut p=PathBuf::from(env::var_os("LOCALAPPDATA").unwrap_or_else(||".".into()));p.push("PenguCast");p.push("settings.txt");p}
fn devices()->Vec<(u32,String)> {
 let mut v=audio::devices().into_iter().filter(|(_,n)|audio::virtual_output(n)).collect::<Vec<_>>();
 v.sort_by_key(|(_,n)|!n.to_lowercase().starts_with("cable input"));v
}
unsafe fn refresh(a:&mut App) {
 let next=devices();if next==a.outputs{return}
 let idx=SendMessageW(a.device,0x147,0,0);
 let selected=if idx>=0 {a.outputs.get(idx as usize).map(|x|x.1.clone())}else{None};
 if a.live && a.active_device.as_ref().is_some_and(|n| !next.iter().any(|x|&x.1==n)) {return}
 a.outputs=next;SendMessageW(a.device,0x14b,0,0);
 for (_,name) in &a.outputs {SendMessageW(a.device,0x143,0,wide(name).as_ptr() as isize);}
 if a.outputs.is_empty(){SendMessageW(a.device,0x143,0,wide("Sin cable virtual detectado").as_ptr() as isize);}
 let i=selected.and_then(|n|a.outputs.iter().position(|x|x.1==n)).unwrap_or(0);
 SendMessageW(a.device,0x14e,i,0);
}
unsafe fn mask(a:&mut App,hidden:bool) {
 a.hidden=hidden;
 for h in [a.ip,a.port] {SendMessageW(h,0x00cc,if hidden {0x2022}else{0},0);InvalidateRect(h,ptr::null(),1);}
 settext(a.hide_button,if hidden {"Mostrar datos"}else{"Ocultar datos"});
}
unsafe fn disconnect(a:&mut App) {
 a.stream.stop();a.live=false;a.active_device=None;a.healthy=false;
 settext(a.button,"Conectar");settext(a.status,"Desconectado");
 InvalidateRect(a.button,ptr::null(),1);
}
unsafe fn connect(a:&mut App) {
 let ip=gettext(a.ip);let port=gettext(a.port);
 let addr=match network::address(&ip,&port){Ok(v)=>v,Err(e)=>{settext(a.status,&e);return}};
 let idx=SendMessageW(a.device,0x147,0,0);
 let device=if idx>=0 {a.outputs.get(idx as usize).map(|x|x.1.clone())}else{None};
 let Some(device)=device else {settext(a.status,"Instala VB-CABLE y actualiza los dispositivos.");return};
 a.stream.start(addr,device.clone());a.active_device=Some(device);a.live=true;
 settext(a.button,"Desconectar");settext(a.status,"Conectando…");mask(a,true);
 InvalidateRect(a.button,ptr::null(),1);
 let p=config();if let Some(d)=p.parent(){let _=fs::create_dir_all(d);}let _=fs::write(p,format!("{}\n{}\n",ip,port));
}
unsafe fn install_audio(h:H,a:&mut App,remove:bool) {
 if matches!(*a.install.lock().unwrap(),vbcable::State::Working(_)){return}
 if vbcable::installed()!=remove {
  refresh(a);let msg=if remove {"VB-CABLE no está instalado."}else if vbcable::endpoint_present(){"VB-CABLE ya está instalado y disponible."}else{"VB-CABLE está instalado. Reinicia Windows si el dispositivo aún no aparece."};
  MessageBoxW(h,wide(msg).as_ptr(),wide("PenguCast").as_ptr(),0x40);return
 }
 let msg=if remove {"Se abrirá el instalador oficial con permisos de administrador. Selecciona Remove Driver para quitar VB-CABLE. Otras aplicaciones que usen el cable dejarán de tenerlo disponible. Windows puede pedir reiniciar. ¿Continuar?"}
 else {"Se descargará VB-CABLE desde VB-Audio y se abrirá su instalador con permisos de administrador. Revisa la licencia en el instalador. Windows puede pedir reiniciar. ¿Continuar?"};
 if MessageBoxW(h,wide(msg).as_ptr(),wide(if remove {"Desinstalar VB-CABLE"}else{"Instalar VB-CABLE"}).as_ptr(),0x24)==6 {
  if remove && a.live {disconnect(a);}
  vbcable::start(a.install.clone(),remove);
 }
}
unsafe fn rounded(dc:H,r:Rect,fill:u32,stroke:u32,rad:i32) {
 let b=CreateSolidBrush(color(fill));let p=CreatePen(0,1,color(stroke));
 let ob=SelectObject(dc,b);let op=SelectObject(dc,p);
 RoundRect(dc,r.left,r.top,r.right,r.bottom,rad,rad);
 SelectObject(dc,ob);SelectObject(dc,op);DeleteObject(b);DeleteObject(p);
}
unsafe fn rect(l:i32,t:i32,r:i32,b:i32)->Rect {Rect{left:l,top:t,right:r,bottom:b}}
unsafe fn draw_button(d:&DrawItem,a:&App) {
 let primary=d.id==110;let close=d.id==122;
 let bg=CreateSolidBrush(color(if d.id==121||close {BG}else{PANEL}));
 FillRect(d.dc,&d.rect,bg);DeleteObject(bg);
 let fill=if primary {if a.live {0x3c465c}else{ACCENT}}else if d.id==121||close {BG}else{PANEL};
 let fill=if d.state&4!=0 {FIELD} else if d.state&1!=0 {if close {0xb83e49}else{0x41485d}}else{fill};
 rounded(d.dc,d.rect,fill,if primary {fill}else{EDGE},10);
 let old=SelectObject(d.dc,a.font);SetBkMode(d.dc,1);SetTextColor(d.dc,color(if d.state&4!=0 {0x687185}else{FG}));
 let s=wide(&gettext(d.hwnd));let mut r=d.rect;DrawTextW(d.dc,s.as_ptr(),-1,&mut r,0x25);
 SelectObject(d.dc,old);
}
unsafe extern "system" fn wnd(h:H,m:u32,w:usize,l:isize)->isize {
 match m {
 0x0084=>{let mut r=Rect::default();GetWindowRect(h,&mut r);let y=(l>>16) as i16 as i32;if y-r.top<65 {return 2}}
 0x0014=>return 1,
 0x0138=>{if APP.is_some(){SetTextColor(w as H,color(if gettext(l)=="PenguCast" {FG}else{MUTED}));SetBkMode(w as H,1);return GetStockObject(5)}}
 0x0133|0x0134=>{if let Some(a)=APP.as_ref(){SetTextColor(w as H,color(FG));SetBkColor(w as H,color(FIELD));return a.field_brush}}
 0x000f=>{let mut p:Paint=mem::zeroed();let dc=BeginPaint(h,&mut p);
  if let Some(a)=APP.as_ref(){
   let mut r=Rect::default();GetClientRect(h,&mut r);FillRect(dc,&r,a.brush);
   rounded(dc,rect(18,72,632,222),PANEL,EDGE,16);
   rounded(dc,rect(18,230,632,354),PANEL,EDGE,16);
   rounded(dc,rect(18,364,632,412),FIELD,EDGE,14);
   rounded(dc,rect(18,420,632,466),PANEL,EDGE,14);
   let dot=if a.healthy {0x39b982}else if a.live {0xe3a74e}else{0x687185};
   rounded(dc,rect(32,382,42,392),dot,dot,10);
   DrawIconEx(dc,20,13,a.icon,46,46,0,0,3);
  }EndPaint(h,&p);return 0}
 0x002b=>{if let Some(a)=APP.as_ref(){draw_button(&*(l as *const DrawItem),a);return 1}}
 0x0111=>{let id=(w&0xffff) as i32;let notice=(w>>16)&0xffff;
  if let Some(a)=APP.as_mut() {
   if notice==0 {match id {
    110=>if a.live {disconnect(a)}else{connect(a)},
    114=>refresh(a),116=>install_audio(h,a,false),119=>install_audio(h,a,true),
    117=>mask(a,!a.hidden),121=>{ShowWindow(h,6);},122=>{SendMessageW(h,0x10,0,0);},
    130=>{
     let state=a.update.lock().unwrap().clone();
     match state {
      updater::State::Ready(path,version,sha)=>{
       let msg=format!("PenguCast {version} está listo. Se cerrará la conexión y se reiniciará la aplicación. ¿Actualizar?");
       if MessageBoxW(h,wide(&msg).as_ptr(),wide("Actualizar PenguCast").as_ptr(),0x24)==6 {
        match updater::launch(&path,&sha) {
         Ok(())=>{SendMessageW(h,0x10,0,0);},
         Err(e)=>{MessageBoxW(h,wide(&e).as_ptr(),wide("PenguCast").as_ptr(),0x10);}
        }
       }
      },
      updater::State::Checking=>(),
      _=>{a.update=updater::start();a.last_update=Instant::now();}
     }
    },_=>()
   }}
   if id==113&&notice==1&&a.live {disconnect(a);connect(a);}
  }return 0}
 0x0113=>{if let Some(a)=APP.as_mut(){
  let state=a.install.lock().unwrap().clone();
  match state {
   vbcable::State::Working(ref msg)=>settext(a.status,msg),
   vbcable::State::Done(ref result)=>{
    *a.install.lock().unwrap()=vbcable::State::Idle;
    refresh(a);let (msg,icon)=match result {Ok(s)=>(s,0x40),Err(s)=>(s,0x10)};
    settext(a.status,msg);MessageBoxW(h,wide(msg).as_ptr(),wide("PenguCast").as_ptr(),icon);
   }
   vbcable::State::Idle=>if a.live {let msg=a.stream.status.lock().unwrap().clone();settext(a.status,&msg);}
  }
  let healthy=a.live&&a.stream.healthy.load(Ordering::SeqCst);
  let update=a.update.lock().unwrap().clone();
  let (label,button)=match update {
   updater::State::Checking=>(format!("Versión {} · Buscando actualizaciones…",updater::VERSION),"Buscando…"),
   updater::State::Current=>(format!("Versión {} · Actualizada",updater::VERSION),"Buscar"),
   updater::State::Ready(_,v,_)=>(format!("Versión {v} disponible · Descargada"),"Actualizar"),
   updater::State::Error(_)=>(format!("Versión {} · Sin conexión de actualización",updater::VERSION),"Reintentar"),
  };
  settext(a.update_label,&label);settext(a.update_button,button);
  if a.last_update.elapsed()>Duration::from_secs(1800) && !matches!(*a.update.lock().unwrap(),updater::State::Ready(..)|updater::State::Checking) {
   a.update=updater::start();a.last_update=Instant::now();
  }
  if healthy!=a.healthy {a.healthy=healthy;InvalidateRect(h,ptr::null(),1);}
  if a.last_scan.elapsed()>Duration::from_secs(3) {
   a.last_scan=Instant::now();
   if matches!(*a.install.lock().unwrap(),vbcable::State::Idle) {
    refresh(a);let installed=vbcable::installed();
    settext(a.install_button,if installed{"VB-CABLE instalado"}else{"Instalar VB-CABLE"});
    EnableWindow(a.uninstall_button,installed as i32);
   }
  }
  }return 0}
 0x0010=>{if let Some(a)=APP.as_mut(){
  if matches!(*a.install.lock().unwrap(),vbcable::State::Working(_)){return 0}
  disconnect(a);
 }DestroyWindow(h);return 0}
 0x0002=>{KillTimer(h,1);PostQuitMessage(0);return 0}
 _=>{}
 }DefWindowProcW(h,m,w,l)
}
fn main(){if updater::apply_if_requested(){return} unsafe{
 SetProcessDPIAware();let instance=GetModuleHandleW(ptr::null());
 let icon=LoadIconW(instance,1usize as *const u16);let brush=CreateSolidBrush(color(BG));let field_brush=CreateSolidBrush(color(FIELD));
 let font=CreateFontW(-16,0,0,0,400,0,0,0,1,0,0,5,0,wide("Segoe UI").as_ptr());
 let title_font=CreateFontW(-25,0,0,0,700,0,0,0,1,0,0,5,0,wide("Segoe UI").as_ptr());
 let cls=wide("PenguCastMicrophone");let wc=WndClass{style:3,proc:Some(wnd),cls_extra:0,wnd_extra:0,instance,icon,cursor:LoadCursorW(0,32512usize as *const u16),background:brush,menu:ptr::null(),name:cls.as_ptr()};
 RegisterClassW(&wc);
 let x=(GetSystemMetrics(0)-650)/2;let y=(GetSystemMetrics(1)-475)/2;
 let h=CreateWindowExW(0x40000,cls.as_ptr(),wide("PenguCast · Micrófono").as_ptr(),0x80000000|0x80000|0x20000,x,y,650,475,0,0,instance,ptr::null_mut());
 if h==0{return}
 SetWindowRgn(h,CreateRoundRectRgn(0,0,651,476,20,20),1);
 let label=|s:&str,x,y,w,hh|control(h,"STATIC",s,0,x,y,w,hh,0,font);
 let btn=|s:&str,x,y,w,hh,id|control(h,"BUTTON",s,0x10000|0xB,x,y,w,hh,id,font);
 control(h,"STATIC","PenguCast",0,74,8,300,32,0,title_font);
 label("Receptor de micrófono",75,40,330,22);
 btn("—",548,18,36,30,121);btn("×",590,18,36,30,122);
 label("Conexión al celular",34,81,330,24);
 let hide_button=btn("Ocultar datos",502,80,112,28,117);
 label("IP del celular",34,111,250,23);label("Puerto",306,111,110,23);
 let ip=control(h,"EDIT","",0x00810080,34,138,254,34,101,font);
 let port=control(h,"EDIT","8080",0x00810080,306,138,110,34,102,font);
 let button=btn("Conectar",440,137,174,36,110);
 label("La conexión se reintenta automáticamente si se interrumpe.",34,185,566,24);
 let saved=fs::read_to_string(config()).unwrap_or_default();let mut lines=saved.lines();settext(ip,lines.next().unwrap_or(""));settext(port,lines.next().unwrap_or("8080"));
 label("Salida de audio virtual",34,237,350,24);
 let device=control(h,"COMBOBOX","",0x00210003,34,266,365,170,113,font);
 btn("Actualizar",410,264,204,32,114);
 let install_button=btn(if vbcable::installed(){"VB-CABLE instalado"}else{"Instalar VB-CABLE"},34,309,180,32,116);
 let uninstall_button=btn("Desinstalar",224,309,175,32,119);
 let status=control(h,"STATIC","Desconectado",0,50,377,560,27,0,font);
 let update_label=label("Buscando actualizaciones…",34,431,420,25);
 let update_button=btn("Buscar",470,427,144,32,130);
 APP=Some(App{stream:network::Shared::new(),install:vbcable::state(),last_scan:Instant::now(),live:false,hidden:false,healthy:false,ip,port,device,button,install_button,uninstall_button,hide_button,status,brush,field_brush,icon,font,outputs:Vec::new(),active_device:None,update:updater::start(),update_label,update_button,last_update:Instant::now()});
 EnableWindow(uninstall_button,vbcable::installed() as i32);
 refresh(APP.as_mut().unwrap());SetTimer(h,1,150,0);ShowWindow(h,1);UpdateWindow(h);
 let mut msg:Msg=mem::zeroed();while GetMessageW(&mut msg,0,0,0)>0 {if IsDialogMessageW(h,&mut msg)==0 {TranslateMessage(&msg);DispatchMessageW(&msg);}}
 APP=None;DeleteObject(font);DeleteObject(title_font);DeleteObject(brush);DeleteObject(field_brush);
}}
