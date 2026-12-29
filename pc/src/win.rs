#![allow(non_snake_case,dead_code)]
use std::ffi::c_void;
pub type H=isize;
pub type P=*mut c_void;
#[repr(C)] #[derive(Clone,Copy,Default)] pub struct Rect {pub left:i32,pub top:i32,pub right:i32,pub bottom:i32}
#[repr(C)] #[derive(Clone,Copy,Default)] pub struct Point {pub x:i32,pub y:i32}
#[repr(C)] pub struct Msg {pub hwnd:H,pub message:u32,pub wparam:usize,pub lparam:isize,pub time:u32,pub pt:Point,pub private:u32}
#[repr(C)] pub struct WndClass {pub style:u32,pub proc:Option<unsafe extern "system" fn(H,u32,usize,isize)->isize>,pub cls_extra:i32,pub wnd_extra:i32,pub instance:H,pub icon:H,pub cursor:H,pub background:H,pub menu:*const u16,pub name:*const u16}
#[repr(C)] pub struct Paint {pub dc:H,pub erase:i32,pub rect:Rect,pub restore:i32,pub update:i32,pub reserved:[u8;32]}
#[repr(C)] pub struct DrawItem {pub ctl_type:u32,pub id:u32,pub item:u32,pub action:u32,pub state:u32,pub hwnd:H,pub dc:H,pub rect:Rect,pub data:usize}
#[link(name="user32")] extern "system" {
 pub fn RegisterClassW(c:*const WndClass)->u16;
 pub fn CreateWindowExW(ex:u32,cls:*const u16,title:*const u16,style:u32,x:i32,y:i32,w:i32,h:i32,parent:H,menu:H,inst:H,param:P)->H;
 pub fn DefWindowProcW(h:H,m:u32,w:usize,l:isize)->isize;
 pub fn GetMessageW(m:*mut Msg,h:H,min:u32,max:u32)->i32;
 pub fn TranslateMessage(m:*const Msg)->i32;
 pub fn DispatchMessageW(m:*const Msg)->isize;
 pub fn ShowWindow(h:H,n:i32)->i32;
 pub fn UpdateWindow(h:H)->i32;
 pub fn SendMessageW(h:H,m:u32,w:usize,l:isize)->isize;
 pub fn SetWindowTextW(h:H,s:*const u16)->i32;
 pub fn GetWindowTextW(h:H,s:*mut u16,n:i32)->i32;
 pub fn SetTimer(h:H,id:usize,ms:u32,cb:usize)->usize;
 pub fn KillTimer(h:H,id:usize)->i32;
 pub fn PostQuitMessage(code:i32);
 pub fn DestroyWindow(h:H)->i32;
 pub fn LoadCursorW(h:H,name:*const u16)->H;
 pub fn LoadIconW(h:H,name:*const u16)->H;
 pub fn SetProcessDPIAware()->i32;
 pub fn MessageBoxW(h:H,text:*const u16,caption:*const u16,flags:u32)->i32;
 pub fn BeginPaint(h:H,p:*mut Paint)->H;
 pub fn EndPaint(h:H,p:*const Paint)->i32;
 pub fn DrawIconEx(dc:H,x:i32,y:i32,icon:H,w:i32,h:i32,step:u32,brush:H,flags:u32)->i32;
 pub fn FillRect(dc:H,r:*const Rect,brush:H)->i32;
 pub fn SetWindowRgn(h:H,region:H,redraw:i32)->i32;
 pub fn GetWindowRect(h:H,r:*mut Rect)->i32;
 pub fn GetClientRect(h:H,r:*mut Rect)->i32;
 pub fn GetSystemMetrics(index:i32)->i32;
 pub fn InvalidateRect(h:H,r:*const Rect,erase:i32)->i32;
 pub fn DrawTextW(dc:H,text:*const u16,len:i32,r:*mut Rect,format:u32)->i32;
 pub fn IsDialogMessageW(h:H,m:*mut Msg)->i32;
 pub fn EnableWindow(h:H,enable:i32)->i32;
}
#[link(name="kernel32")] extern "system" {
 pub fn GetModuleHandleW(name:*const u16)->H;
 pub fn WaitForSingleObject(h:H,ms:u32)->u32;
 pub fn CloseHandle(h:H)->i32;
}
#[link(name="gdi32")] extern "system" {
 pub fn CreateSolidBrush(color:u32)->H;
 pub fn CreatePen(style:i32,width:i32,color:u32)->H;
 pub fn SelectObject(dc:H,obj:H)->H;
 pub fn DeleteObject(obj:H)->i32;
 pub fn RoundRect(dc:H,l:i32,t:i32,r:i32,b:i32,w:i32,h:i32)->i32;
 pub fn CreateRoundRectRgn(l:i32,t:i32,r:i32,b:i32,w:i32,h:i32)->H;
 pub fn GetStockObject(index:i32)->H;
 pub fn SetBkMode(dc:H,mode:i32)->i32;
 pub fn SetTextColor(dc:H,color:u32)->u32;
 pub fn SetBkColor(dc:H,color:u32)->u32;
 pub fn CreateFontW(height:i32,width:i32,esc:i32,orient:i32,weight:i32,italic:u32,under:u32,strike:u32,charset:u32,out:u32,clip:u32,quality:u32,pitch:u32,face:*const u16)->H;
}
pub fn wide(s:&str)->Vec<u16> {s.encode_utf16().chain(Some(0)).collect()}
pub unsafe fn gettext(h:H)->String {let mut v=[0u16;512];let n=GetWindowTextW(h,v.as_mut_ptr(),512);String::from_utf16_lossy(&v[..n.max(0) as usize])}
pub unsafe fn settext(h:H,s:&str) {if gettext(h)!=s {SetWindowTextW(h,wide(s).as_ptr());}}
