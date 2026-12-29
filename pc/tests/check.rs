#![allow(dead_code)]
#[path="../src/win.rs"] mod win;
#[path="../src/audio.rs"] mod audio;
#[path="../src/resample.rs"] mod resample;
#[path="../src/network.rs"] mod network;
#[path="../src/vbcable.rs"] mod vbcable;
#[test] fn local_addresses_only() {
 assert!(network::address("192.168.1.12","8080").is_ok());
 assert!(network::address("127.0.0.1","65535").is_ok());
 assert!(network::address("8.8.8.8","8080").is_err());
 assert!(network::address("192.168.1.12","0").is_err());
 assert!(network::address("192.168.1.12","65536").is_err());
}
#[test] fn virtual_device_detection() {
 assert!(audio::virtual_output("CABLE Input (VB-Audio Virtual)"));
 assert!(!audio::virtual_output("Speakers (Realtek Audio)"));
}
#[test] fn silent_audio_output() {
 let devices=audio::devices();
 let Some((id,_))=devices.first() else {return};
 let mut out=audio::Output::new(*id,48000).expect("abrir salida");
 for _ in 0..5 {out.write(&[0;1920],||true).unwrap();}
}
