use std::{env,fs,path::PathBuf,process::Command};
fn main() {
    println!("cargo:rerun-if-changed=assets/PenguCast.ico");
    let out=PathBuf::from(env::var_os("OUT_DIR").unwrap());
    let icon=PathBuf::from(env::var_os("CARGO_MANIFEST_DIR").unwrap()).join("assets/PenguCast.ico");
    let rc=out.join("icon.rc");
    fs::write(&rc,format!("1 ICON \"{}\"\n",icon.display().to_string().replace('\\',"/"))).unwrap();
    let msvc=env::var("CARGO_CFG_TARGET_ENV").unwrap_or_default()=="msvc";
    let obj=out.join(if msvc {"icon.res"}else{"icon.o"});
    let result=if msvc {
        Command::new("rc.exe").arg(format!("/fo{}",obj.display())).arg(&rc).status()
    } else {
        let tool=env::var("PENGUCAST_WINDRES").unwrap_or_else(|_|"x86_64-w64-mingw32-windres".into());
        Command::new(tool).arg("-i").arg(&rc).arg("-o").arg(&obj).args(["-O","coff"]).status()
    };
    if result.map(|s|s.success()).unwrap_or(false) {
        println!("cargo:rustc-link-arg={}",obj.display());
    } else {println!("cargo:warning=No se encontró el compilador de recursos. El EXE se compilará sin icono integrado.");}
}
