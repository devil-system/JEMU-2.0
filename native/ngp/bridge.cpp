// JEMU JNI adapter. The emulation core in vendor/ is MIT licensed; see vendor/LICENSE.
#include <jni.h>
#include "ngpc_core.h"
#include <array>
#include <vector>
#include <new>

namespace {
struct Pocket {
 ngpc_t* m = ngpc_create();
 std::array<uint16_t,160*152> video{};
 std::array<jint,160*152> rgb{};
 std::array<int16_t,4096> audio{};
 ~Pocket(){ngpc_destroy(m);}
};
Pocket* pocket(jlong h){return reinterpret_cast<Pocket*>(h);}
void fail(JNIEnv* e,const char* text){e->ThrowNew(e->FindClass("java/lang/IllegalStateException"),text);}
}
extern "C" {
JNIEXPORT jlong JNICALL Java_jemu_system_ngp_NativePocket_create(JNIEnv* e,jclass,jbyteArray bios,jboolean mono){
 try {
  Pocket* p=new Pocket;
  if(!p->m){delete p;fail(e,"Cannot create Neo Geo Pocket core");return 0;}
  std::vector<uint8_t> b(e->GetArrayLength(bios));
  e->GetByteArrayRegion(bios,0,(jsize)b.size(),reinterpret_cast<jbyte*>(b.data()));
  if(ngpc_load_bios(p->m,b.data(),b.size())!=0){delete p;fail(e,"Invalid Pocket BIOS (expected 64 KB)");return 0;}
  ngpc_set_k1ge_console(p->m,mono?1:0);
  ngpc_set_timing_silicon(p->m,10,8);
  ngpc_set_language(p->m,1);
  return reinterpret_cast<jlong>(p);
 }catch(const std::exception& ex){fail(e,ex.what());return 0;}
}
JNIEXPORT void JNICALL Java_jemu_system_ngp_NativePocket_destroy(JNIEnv*,jclass,jlong h){delete pocket(h);}
JNIEXPORT void JNICALL Java_jemu_system_ngp_NativePocket_load(JNIEnv* e,jclass,jlong h,jbyteArray rom){
 try {
  std::vector<uint8_t> b(e->GetArrayLength(rom));
  e->GetByteArrayRegion(rom,0,(jsize)b.size(),reinterpret_cast<jbyte*>(b.data()));
  if(ngpc_load_rom(pocket(h)->m,b.data(),b.size())!=0)fail(e,"Cannot load Pocket cartridge");
 }catch(const std::exception& ex){fail(e,ex.what());}
}
JNIEXPORT void JNICALL Java_jemu_system_ngp_NativePocket_reset(JNIEnv*,jclass,jlong h){ngpc_reset(pocket(h)->m,NGPC_RESET_HANDOFF);ngpc_set_language(pocket(h)->m,1);}
JNIEXPORT jint JNICALL Java_jemu_system_ngp_NativePocket_advance(JNIEnv* e,jclass,jlong h,jint buttons,jintArray video,jshortArray audio,jlongArray info,jboolean single){
 try {
  Pocket* p=pocket(h);uint8_t pad=uint8_t(buttons&127);
  ngpc_write_mem(p->m,0xb0,&pad,1);
  ngpc_summary_t s{};
  if(single)ngpc_run(p->m,1,nullptr,0,&s);else ngpc_run_frames(p->m,1,1000000,&s);
  ngpc_cpu_t cpu{};ngpc_get_cpu(p->m,&cpu);
  jlong data[6]={(jlong)s.total_cycles,(jlong)cpu.pc,s.stop_status,s.frame_count,s.stop_pc,s.stop_opcode};
  e->SetLongArrayRegion(info,0,6,data);
  if(video && ngpc_get_framebuffer(p->m,p->video.data(),(uint32_t)p->video.size())==p->video.size()){
   for(size_t i=0;i<p->video.size();i++){unsigned c=p->video[i];p->rgb[i]=0xff000000|((c&15)*17<<16)|(((c>>4)&15)*17<<8)|(((c>>8)&15)*17);}
   e->SetIntArrayRegion(video,0,(jsize)p->rgb.size(),p->rgb.data());
  }
  unsigned frames=ngpc_get_audio(p->m,p->audio.data(),(uint32_t)(p->audio.size()/2));
  if(audio && frames)e->SetShortArrayRegion(audio,0,frames*2,reinterpret_cast<jshort*>(p->audio.data()));
  return frames;
 }catch(const std::exception& ex){fail(e,ex.what());return 0;}
}
JNIEXPORT jbyteArray JNICALL Java_jemu_system_ngp_NativePocket_read(JNIEnv* e,jclass,jlong h,jint address,jint length){
 if(length<0||length>0x1000000){fail(e,"Invalid memory read length");return nullptr;}
 std::vector<uint8_t> bytes(length);ngpc_read_mem(pocket(h)->m,address&0xffffff,bytes.data(),length);
 jbyteArray out=e->NewByteArray(length);if(out)e->SetByteArrayRegion(out,0,length,reinterpret_cast<jbyte*>(bytes.data()));return out;
}
JNIEXPORT void JNICALL Java_jemu_system_ngp_NativePocket_write(JNIEnv*,jclass,jlong h,jint address,jint value){ngpc_bus_write(pocket(h)->m,address&0xffffff,(uint8_t)value);}
JNIEXPORT jintArray JNICALL Java_jemu_system_ngp_NativePocket_registers(JNIEnv* e,jclass,jlong h){
 ngpc_cpu_t c{};ngpc_get_cpu(pocket(h)->m,&c);jint r[10];for(int i=0;i<8;i++)r[i]=c.regs[i];r[8]=c.pc;r[9]=c.sr_raw;
 jintArray out=e->NewIntArray(10);if(out)e->SetIntArrayRegion(out,0,10,r);return out;
}
JNIEXPORT jboolean JNICALL Java_jemu_system_ngp_NativePocket_dirty(JNIEnv*,jclass,jlong h){return ngpc_flash_dirty(pocket(h)->m)!=0;}
JNIEXPORT jbyteArray JNICALL Java_jemu_system_ngp_NativePocket_flash(JNIEnv* e,jclass,jlong h){
 std::vector<uint8_t> b(0x400000);ngpc_flash_peek(pocket(h)->m,0x200000,b.data(),0x200000);ngpc_flash_peek(pocket(h)->m,0x800000,b.data()+0x200000,0x200000);
 jbyteArray out=e->NewByteArray((jsize)b.size());if(out)e->SetByteArrayRegion(out,0,(jsize)b.size(),reinterpret_cast<jbyte*>(b.data()));return out;
}
JNIEXPORT void JNICALL Java_jemu_system_ngp_NativePocket_restoreFlash(JNIEnv* e,jclass,jlong h,jbyteArray bytes){
 if(e->GetArrayLength(bytes)!=0x400000){fail(e,"Invalid Pocket flash save");return;}
 std::vector<uint8_t> b(0x400000);e->GetByteArrayRegion(bytes,0,(jsize)b.size(),reinterpret_cast<jbyte*>(b.data()));
 ngpc_flash_restore(pocket(h)->m,0x200000,b.data(),0x200000);ngpc_flash_restore(pocket(h)->m,0x800000,b.data()+0x200000,0x200000);ngpc_flash_clear_dirty(pocket(h)->m);
}
JNIEXPORT void JNICALL Java_jemu_system_ngp_NativePocket_clearDirty(JNIEnv*,jclass,jlong h){ngpc_flash_clear_dirty(pocket(h)->m);}
}
