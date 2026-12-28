package com.nitivista.app;
import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.graphics.*;
import android.hardware.display.*;
import android.media.projection.MediaProjection;
import android.opengl.*;
import android.os.*;
import android.view.*;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import java.nio.*;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;
public class OverlayService extends AccessibilityService{
 static OverlayService self;
 static final String[] NAMES={"Nitidez","Color","Contraste","Brillo de luces","Sombras","Cine","Profundidad","Temperatura","Viñeta","Intensidad IA"};
static volatile int[] val={40,55,55,20,50,20,30,50,0,0};
static final int[] DEF=val.clone();
static volatile boolean split=false,ai=false;
android.widget.TextView recLabel;long recStart;
final Runnable recTick=new Runnable(){public void run(){
 if(recLabel==null)return;
 long s=(android.os.SystemClock.elapsedRealtime()-recStart)/1000;
 recLabel.setText(String.format(java.util.Locale.US,"● REC %02d:%02d",s/60,s%60));
 ui.postDelayed(this,1000);}};
void showRec(){ui.post(()->{
 recLabel=new android.widget.TextView(this);
 recLabel.setTextColor(0xFFFF3B30);recLabel.setTextSize(15);recLabel.setBackgroundColor(0xCC000000);recLabel.setPadding(20,6,20,6);
 WindowManager.LayoutParams p=params(-2,-2,WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
 p.gravity=Gravity.TOP|Gravity.CENTER_HORIZONTAL;p.y=40;
 wm.addView(recLabel,p);recStart=android.os.SystemClock.elapsedRealtime();ui.post(recTick);});}
void hideRec(){ui.post(()->{ui.removeCallbacks(recTick);
 if(recLabel!=null){try{wm.removeView(recLabel);}catch(Exception e){}recLabel=null;}});}
static volatile boolean recording;
int vTrack=-1,aTrack=-1;
boolean audioOn=false;
volatile boolean arun=false;
Thread athread;
android.media.AudioRecord arec;
android.media.MediaCodec aenc;
final Object muxLock=new Object();
void tryStart(){ if(!started && vTrack>=0 && (aTrack>=0 || !audioOn)){ muxer.start(); started=true; } }
void releaseAudio(){
 try{ if(arec!=null){arec.stop();arec.release();} }catch(Exception e){}
 arec=null;
 try{ if(aenc!=null){aenc.stop();aenc.release();} }catch(Exception e){}
 aenc=null;
}
void startAudio(){
 audioOn=false;
 if(projection==null) return;
 try{
  android.media.AudioPlaybackCaptureConfiguration cfg=new android.media.AudioPlaybackCaptureConfiguration.Builder(projection)
   .addMatchingUsage(android.media.AudioAttributes.USAGE_GAME)
   .addMatchingUsage(android.media.AudioAttributes.USAGE_MEDIA).build();
  android.media.AudioFormat af=new android.media.AudioFormat.Builder()
   .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
   .setSampleRate(44100).setChannelMask(android.media.AudioFormat.CHANNEL_IN_STEREO).build();
  arec=new android.media.AudioRecord.Builder().setAudioPlaybackCaptureConfig(cfg).setAudioFormat(af).setBufferSizeInBytes(44100*4).build();
  android.media.MediaFormat amf=android.media.MediaFormat.createAudioFormat("audio/mp4a-latm",44100,2);
  amf.setInteger(android.media.MediaFormat.KEY_AAC_PROFILE,android.media.MediaCodecInfo.CodecProfileLevel.AACObjectLC);
  amf.setInteger(android.media.MediaFormat.KEY_BIT_RATE,128000);
  aenc=android.media.MediaCodec.createEncoderByType("audio/mp4a-latm");
  aenc.configure(amf,null,null,android.media.MediaCodec.CONFIGURE_FLAG_ENCODE);
  aenc.start();
  audioOn=true;
  arun=true;
  athread=new Thread(this::audioLoop);
  athread.start();
 }catch(Exception e){
  android.util.Log.e("Nitivista","audio",e);
  audioOn=false;
  releaseAudio();
 }
}
void audioLoop(){
 android.media.MediaCodec.BufferInfo info=new android.media.MediaCodec.BufferInfo();
 byte[] buf=new byte[4096];
 try{
  arec.startRecording();
  while(arun){
   int n=arec.read(buf,0,buf.length);
   if(n>0){
    int ib=aenc.dequeueInputBuffer(10000);
    if(ib>=0){
     java.nio.ByteBuffer in=aenc.getInputBuffer(ib);
     in.clear();
     int c=Math.min(n,in.remaining());
     in.put(buf,0,c);
     aenc.queueInputBuffer(ib,0,c,System.nanoTime()/1000,0);
    }
   }
   drainAudio(info);
  }
  int ib=aenc.dequeueInputBuffer(100000);
  if(ib>=0) aenc.queueInputBuffer(ib,0,0,System.nanoTime()/1000,android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM);
  for(int t=0;t<20;t++){ drainAudio(info); if((info.flags&android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0) break; }
 }catch(Exception e){
  android.util.Log.e("Nitivista","audioLoop",e);
 }
}
void drainAudio(android.media.MediaCodec.BufferInfo info){
 while(true){
  int o=aenc.dequeueOutputBuffer(info,0);
  if(o==android.media.MediaCodec.INFO_TRY_AGAIN_LATER) return;
  if(o==android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
   synchronized(muxLock){ aTrack=muxer.addTrack(aenc.getOutputFormat()); tryStart(); }
  } else if(o>=0){
   if(started && info.size>0 && (info.flags&android.media.MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
    synchronized(muxLock){ muxer.writeSampleData(aTrack,aenc.getOutputBuffer(o),info); }
   }
   aenc.releaseOutputBuffer(o,false);
   if((info.flags&android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0) return;
  }
 }
}
android.media.MediaCodec enc;
android.media.MediaMuxer muxer;
android.view.Surface inSurf;
android.opengl.EGLDisplay encDisp;
android.opengl.EGLContext encCtx;
android.opengl.EGLSurface encSurf;
int encW,encH,track;
boolean started;
String recName;android.net.Uri recUri;android.os.ParcelFileDescriptor recPfd;
static volatile int level=2;static volatile boolean safe=true,fxaa=false,smaa=false;long lastDrop;
final Runnable guard=new Runnable(){public void run(){
 if(projection==null)return;
 int temp=registerReceiver(null,new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)).getIntExtra("temperature",0);
 long now=SystemClock.elapsedRealtime();
 if(ai&&temp>=410&&now-lastDrop>90000){
  if(level>1)level--;else if(temp>=440)ai=false;else{ui.postDelayed(this,5000);return;}
  lastDrop=now;redraw();hidePanel();
  android.widget.Toast.makeText(OverlayService.this,T.t("Teléfono caliente: IA reducida"),1).show();}
 ui.postDelayed(this,5000);}};
static volatile boolean original=false;
android.widget.ScrollView panel;
android.widget.TextView meter;int frames,shown;static volatile boolean gen=false;long last;
static volatile boolean mFps=true,mTemp=true;
static volatile int mSize=14,mColor=0,mPos=0;
static final int[] FPS_COLORS={0xFF00FF99,0xFFFFFFFF,0xFFFFC857,0xFF59C3FF,0xFFFF5C5C};
void loadFps(){android.content.SharedPreferences sp=getSharedPreferences("f",0);mFps=sp.getBoolean("ff",true);mTemp=sp.getBoolean("ft",true);mSize=sp.getInt("fz",14);mColor=sp.getInt("fc",0);mPos=sp.getInt("fp",0);}
void fpsSave(){getSharedPreferences("f",0).edit().putBoolean("ff",mFps).putBoolean("ft",mTemp).putInt("fz",mSize).putInt("fc",mColor).putInt("fp",mPos).apply();}
void refreshMeter(){hidePanel();meter(meter!=null);toggle();}
android.view.View scrim;
final Runnable tick=new Runnable(){public void run(){
 if(meter==null)return;long now=SystemClock.elapsedRealtime();
 int temp=registerReceiver(null,new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)).getIntExtra("temperature",0);
 String tx=""; if(mFps) tx+="FPS "+Math.round(frames*1000f/Math.max(1,now-last))+(gen?" → "+Math.round(shown*1000f/Math.max(1,now-last)):""); if(mTemp){ if(tx.length()>0) tx+="  ·  "; tx+=T.t("Batería")+" "+temp/10f+"°C"; } meter.setText(tx);
 frames=0;shown=0;last=now;ui.postDelayed(this,1000);}};
void meter(boolean on){ loadFps();
 ui.removeCallbacks(tick);if(meter!=null){wm.removeView(meter);meter=null;}
 if(!on)return;
 meter=new android.widget.TextView(this);meter.setTextColor(FPS_COLORS[mColor]);meter.setTextSize(mSize);meter.setBackgroundColor(0x99000000);meter.setPadding(16,4,16,4);
 WindowManager.LayoutParams p=params(-2,-2,WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);p.gravity=(mPos==0?Gravity.TOP:Gravity.BOTTOM)|Gravity.CENTER_HORIZONTAL;p.alpha=.8f;
 wm.addView(meter,p);frames=0;last=SystemClock.elapsedRealtime();ui.postDelayed(tick,1000);
}
 final Handler ui=new Handler(Looper.getMainLooper());
 MediaProjection projection;VirtualDisplay display;GLSurfaceView view;Button close;
 WindowManager wm;WindowManager.LayoutParams lp;SurfaceTexture tex;Surface surface;
 volatile int w,h;boolean visible=true,ready=false;
 protected void onServiceConnected(){self=this;
 ai=getSharedPreferences("f",0).getBoolean("ai",false);level=getSharedPreferences("f",0).getInt("lv",2);safe=getSharedPreferences("f",0).getBoolean("sf",true);fxaa=getSharedPreferences("f",0).getBoolean("fx",false);smaa=getSharedPreferences("f",0).getBoolean("sm",false);load();}
int slot(){return getSharedPreferences("f",0).getInt("slot",0);}
void load(){int[] n=DEF.clone();int s=slot();for(int i=0;i<n.length;i++)n[i]=getSharedPreferences("f",0).getInt("s"+s+"v"+i,n[i]);val=n;redraw();}
 public void onAccessibilityEvent(AccessibilityEvent e){}
 public void onInterrupt(){}
 public boolean onUnbind(Intent i){stop();self=null;return false;}

 WindowManager.LayoutParams params(int width,int height,int flags){
  WindowManager.LayoutParams p=new WindowManager.LayoutParams(width,height,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
   flags|WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT);
  p.setFitInsetsTypes(0);
  p.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
  return p;
 }
 void start(MediaProjection p){
  stopOverlay();
  projection=p;visible=true;ready=false;
  wm=getSystemService(WindowManager.class);
  Rect r=wm.getMaximumWindowMetrics().getBounds();w=r.width();h=r.height();
  p.registerCallback(new MediaProjection.Callback(){
   public void onStop(){if(projection==p)stop();}
   public void onCapturedContentVisibilityChanged(boolean v){if(projection==p){visible=v;alpha();}}
   public void onCapturedContentResize(int nw,int nh){
    if(projection!=p)return;
    w=nw;h=nh;
    if(tex!=null)tex.setDefaultBufferSize(nw,nh);
    if(display!=null)display.resize(nw,nh,getResources().getDisplayMetrics().densityDpi);
   }
  },ui);
  view=new GLSurfaceView(this);view.setEGLContextClientVersion(2);
  view.setRenderer(new Filter());view.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
  lp=params(-1,-1,WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);lp.alpha=0;
  wm.addView(view,lp);
  original=false;gen=false;
  close=new Button(this);close.setText("☰");close.setAlpha(.35f);close.setTextColor(Color.WHITE);close.setPadding(0,0,0,0);close.setMinWidth(0);close.setMinHeight(0);
 android.graphics.drawable.GradientDrawable dot=new android.graphics.drawable.GradientDrawable();dot.setShape(1);dot.setColor(0x99000000);close.setBackground(dot);close.setOnClickListener(v->toggle());
  WindowManager.LayoutParams c=params(72,72,0);c.gravity=Gravity.TOP|Gravity.START;
  android.content.SharedPreferences sp=getSharedPreferences("f",0);c.x=sp.getInt("bx",0);c.y=sp.getInt("by",0);
 wm.addView(close,c);handleParams=c;place();
 final float[] t=new float[3];final int[] mode={0};
 close.setOnTouchListener((v,e)->{
  float dx=e.getRawX()-t[0],dy=e.getRawY()-t[1];
  boolean edge=sp.getBoolean("eg",true);
  if(e.getAction()==MotionEvent.ACTION_DOWN){t[0]=e.getRawX();t[1]=e.getRawY();t[2]=c.y;mode[0]=0;v.setAlpha(.8f);}
  else if(e.getAction()==MotionEvent.ACTION_MOVE){
   if(mode[0]==0&&Math.abs(dx)+Math.abs(dy)>24)mode[0]=edge&&Math.abs(dx)>Math.abs(dy)?2:1;
   if(mode[0]==1){c.y=(int)(t[2]+dy);if(!edge)c.x=(int)Math.max(0,e.getRawX()-36);wm.updateViewLayout(v,c);}}
  else if(e.getAction()==MotionEvent.ACTION_UP){
   int sw=wm.getMaximumWindowMetrics().getBounds().width();
   boolean right=sp.getBoolean("er",false),now=e.getRawX()>sw/2f;
   if(mode[0]==0)v.performClick();
   else if(edge&&now!=right)sp.edit().putBoolean("er",now).putInt("by",c.y).apply();
   else{sp.edit().putInt("by",c.y).putInt("bx",c.x).apply();if(mode[0]==2)v.performClick();}
   place();}
  else if(e.getAction()==MotionEvent.ACTION_CANCEL)place();
  return true;});
 ui.postDelayed(guard,5000);meter(sp.getBoolean("m",true));
 }
 WindowManager.LayoutParams handleParams;
 void place(){
  if(close==null||handleParams==null)return;
  android.content.SharedPreferences sp=getSharedPreferences("f",0);
  boolean edge=sp.getBoolean("eg",true),right=sp.getBoolean("er",false);
  android.graphics.drawable.GradientDrawable g=new android.graphics.drawable.GradientDrawable();
  g.setColor(edge?0xFFFFFFFF:0x99000000);
  if(edge){float r=20;g.setCornerRadii(right?new float[]{r,r,0,0,0,0,r,r}:new float[]{0,0,r,r,r,r,0,0});}else g.setShape(1);
  close.setBackground(g);close.setText(edge?"":"☰");close.setAlpha(edge?.25f:.35f);
  handleParams.width=edge?26:72;handleParams.height=edge?170:72;
  handleParams.gravity=Gravity.TOP|(edge&&right?Gravity.END:Gravity.START);
  handleParams.x=edge?0:sp.getInt("bx",0);handleParams.y=sp.getInt("by",300);
  wm.updateViewLayout(close,handleParams);
 }
 void redraw(){if(view!=null)view.requestRender();}
 int scroll;
 void hidePanel(){if(scrim!=null){try{wm.removeView(scrim);}catch(Exception e){}scrim=null;}if(panel!=null){scroll=panel.getScrollY();wm.removeView(panel);panel=null;}}
 void add(android.widget.LinearLayout box,String t,Runnable r){
  Button b=new Button(this);b.setText(t);b.setAllCaps(false);b.setTextColor(Color.WHITE);
  android.graphics.drawable.GradientDrawable g=new android.graphics.drawable.GradientDrawable();g.setCornerRadius(30);
  g.setColor(t.startsWith("✔")?MainActivity.ACC[getSharedPreferences("f",0).getInt("ac",0)%4]:0xFF26344A);b.setBackground(g);
  android.widget.LinearLayout.LayoutParams m=new android.widget.LinearLayout.LayoutParams(-1,-2);m.topMargin=12;
  b.setOnClickListener(v->r.run());box.addView(b,m);}
 void preset(int[] p){int[] n=val.clone();System.arraycopy(p,0,n,0,p.length);val=n;save();hidePanel();toggle();redraw();}
 void save(){android.content.SharedPreferences.Editor e=getSharedPreferences("f",0).edit();for(int i=0;i<val.length;i++)e.putInt("s"+slot()+"v"+i,val[i]);e.apply();}
 void head(android.widget.LinearLayout box,String t){android.widget.TextView h=new android.widget.TextView(this);h.setText(T.t(t));h.setTextSize(13);h.setTextColor(0xFF00A884);h.setPadding(0,28,0,8);box.addView(h);}
 void toggle(){
  if(panel!=null){hidePanel();return;}
  android.widget.LinearLayout box=new android.widget.LinearLayout(this);box.setOrientation(1);box.setPadding(24,24,24,24);
  add(box,T.t(getSharedPreferences("f",0).getBoolean("eg",true)?"Ocultar en el borde: SÍ":"Ocultar en el borde: NO"),()->{android.content.SharedPreferences sp=getSharedPreferences("f",0);sp.edit().putBoolean("eg",!sp.getBoolean("eg",true)).apply();hidePanel();place();toggle();});
 add(box,T.t(recording?"Detener grabación":"Grabar video"),()->{hidePanel();GLSurfaceView gv=view;if(gv!=null){if(recording)gv.queueEvent(()->stopRec());else gv.queueEvent(()->startRec());}toggle();});
 add(box,T.t("Cerrar panel"),()->hidePanel());
  add(box,T.t("Antes / Después"),()->{original=!original;redraw();});
add(box,ai?T.t("IA: ACTIVADA"):T.t("IA: DESACTIVADA"),()->{ai=!ai;getSharedPreferences("f",0).edit().putBoolean("ai",ai).apply();if(ai&&val[9]==0){val[9]=60;save();}hidePanel();toggle();redraw();});
head(box,"IA · EXTRAS");
add(box,T.t("Nivel IA")+": "+level,()->{level=level%3+1;getSharedPreferences("f",0).edit().putInt("lv",level).apply();hidePanel();toggle();redraw();});
android.widget.TextView av=new android.widget.TextView(this);av.setText(T.t("IA experimental: puede no funcionar en todos los dispositivos"));av.setTextColor(0xFFFFC857);box.addView(av);
add(box,T.t(mFps?"Mostrar FPS: SÍ":"Mostrar FPS: NO"),()->{mFps=!mFps;fpsSave();refreshMeter();});
add(box,T.t(mTemp?"Mostrar temperatura: SÍ":"Mostrar temperatura: NO"),()->{mTemp=!mTemp;fpsSave();refreshMeter();});
add(box,"Posición del contador: "+(mPos==0?"arriba":"abajo"),()->{mPos=1-mPos;fpsSave();refreshMeter();});
add(box,"Tamaño del contador: "+mSize,()->{mSize=mSize>=22?10:mSize+4;fpsSave();refreshMeter();});
add(box,"Color del contador: "+(mColor+1),()->{mColor=(mColor+1)%FPS_COLORS.length;fpsSave();refreshMeter();});
add(box,T.t("Medidor FPS / °C"),()->{boolean on=meter==null;getSharedPreferences("f",0).edit().putBoolean("m",on).apply();meter(on);});
add(box,T.t(gen?"Fotogramas: ACTIVADOS":"Fotogramas: APAGADOS"),()->{gen=!gen;hidePanel();toggle();redraw();});
android.widget.TextView fw=new android.widget.TextView(this);fw.setText(T.t("Experimental: puede añadir retraso y defectos"));fw.setTextColor(0xFFFFC857);box.addView(fw);
add(box,"Anime",()->preset(new int[]{35,70,58,25,55,0,15,50,0}));
add(box,T.t("Texto"),()->preset(new int[]{60,50,60,0,55,0,0,50,0}));
add(box,T.t("Pantalla dividida"),()->{split=!split;redraw();});
   for(int i=0;i<6;i++){final int k=i;add(box,(i==slot()?"✔ ":"")+getSharedPreferences("f",0).getString("n"+i,T.t("Juego ")+(i+1)),()->{getSharedPreferences("f",0).edit().putInt("slot",k).apply();load();hidePanel();toggle();});}
 head(box,"PERFILES");
 add(box,T.t("Gama baja"),()->{fxaa=false;smaa=false;getSharedPreferences("f",0).edit().putBoolean("fx",false).putBoolean("sm",false).apply();ai=false;gen=false;getSharedPreferences("f",0).edit().putBoolean("ai",false).apply();preset(new int[]{35,55,55,0,50,0,0,50,0});});
 add(box,T.t("Realista"),()->preset(new int[]{45,52,55,15,55,25,45,50,0}));
  add(box,T.t("Vívido"),()->preset(new int[]{55,75,62,30,55,0,35,50,0}));
  add(box,T.t("Cine"),()->preset(new int[]{30,45,62,35,45,80,30,58,35}));
  add(box,T.t("Amanecer"),()->preset(new int[]{40,60,58,30,60,20,30,75,10}));
  add(box,T.t("Monótono"),()->preset(new int[]{40,20,68,20,55,60,30,50,10}));
  add(box,T.t("Película pop"),()->preset(new int[]{55,80,66,35,55,30,35,60,20}));
  add(box,T.t("Cristal"),()->preset(new int[]{50,60,55,55,55,10,30,50,0}));
  add(box,T.t("Blanc"),()->preset(new int[]{35,40,50,60,70,0,20,50,0}));
  add(box,T.t("Película de aura"),()->preset(new int[]{45,65,60,55,55,35,40,55,35}));
  head(box,"IMAGEN");
 add(box,T.t(smaa?"Suavizado SMAA: SÍ":"Suavizado SMAA: NO"),()->{smaa=!smaa;getSharedPreferences("f",0).edit().putBoolean("sm",smaa).apply();hidePanel();toggle();redraw();});
 add(box,T.t(fxaa?"Suavizado FXAA: SÍ":"Suavizado FXAA: NO"),()->{fxaa=!fxaa;getSharedPreferences("f",0).edit().putBoolean("fx",fxaa).apply();hidePanel();toggle();redraw();});
 add(box,T.t(safe?"Proteger luces y sombras: SÍ":"Proteger luces y sombras: NO"),()->{safe=!safe;getSharedPreferences("f",0).edit().putBoolean("sf",safe).apply();hidePanel();toggle();redraw();});
 for(int i=0;i<NAMES.length;i++){
   final int k=i;
   android.widget.TextView l=new android.widget.TextView(this);l.setText(T.t(NAMES[i])+": "+val[i]+"%");l.setTextColor(MainActivity.dark(this)?Color.WHITE:Color.BLACK);box.addView(l);
   android.widget.SeekBar s=new android.widget.SeekBar(this);s.setProgress(val[i]);
   s.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener(){
    public void onProgressChanged(android.widget.SeekBar a,int n,boolean u){l.setText(T.t(NAMES[k])+": "+n+"%");val[k]=n;redraw();}
    public void onStartTrackingTouch(android.widget.SeekBar a){}
    public void onStopTrackingTouch(android.widget.SeekBar a){save();}});
   box.addView(s);
  }
  add(box,T.t("Restablecer"),()->preset(DEF));
 add(box,T.t("Apagar filtro"),()->stop());
  panel=new android.widget.ScrollView(this);panel.setBackgroundColor(MainActivity.dark(this)?0xE6111111:0xE6F2F5FA);panel.addView(box);
  WindowManager.LayoutParams q=params(650,-1,0);q.gravity=getSharedPreferences("f",0).getBoolean("er",false)?Gravity.END:Gravity.START;
  scrim=new android.view.View(this);scrim.setOnTouchListener((sv2,ev)->{if(ev.getAction()==MotionEvent.ACTION_DOWN)hidePanel();return true;});wm.addView(scrim,params(-1,-1,0));wm.addView(panel,q);
  final int at=scroll;final android.widget.ScrollView sv=panel;sv.post(()->sv.scrollTo(0,at));
 }
 void alpha(){if(view==null)return;lp.alpha=visible&&ready?1:0;wm.updateViewLayout(view,lp);}
 void say(String m){ui.post(()->android.widget.Toast.makeText(this,m,1).show());}
 void startRec(){
  if(recording||view==null||view.getWidth()<2)return;
  try{
   encW=view.getWidth()&~1;encH=view.getHeight()&~1;
   android.media.MediaFormat f=android.media.MediaFormat.createVideoFormat("video/avc",encW,encH);
   f.setInteger(android.media.MediaFormat.KEY_COLOR_FORMAT,android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
   f.setInteger(android.media.MediaFormat.KEY_BIT_RATE,6000000);
   f.setInteger(android.media.MediaFormat.KEY_FRAME_RATE,30);
   f.setInteger(android.media.MediaFormat.KEY_I_FRAME_INTERVAL,1);
   enc=android.media.MediaCodec.createEncoderByType("video/avc");
   enc.configure(f,null,null,android.media.MediaCodec.CONFIGURE_FLAG_ENCODE);
   inSurf=enc.createInputSurface();
   enc.start();
   recName="Nitivista_"+new java.text.SimpleDateFormat("yyyyMMdd_HHmmss",java.util.Locale.US).format(new java.util.Date())+".mp4";
   android.content.ContentValues cv=new android.content.ContentValues();
   cv.put(android.provider.MediaStore.Video.Media.DISPLAY_NAME,recName);
   cv.put(android.provider.MediaStore.Video.Media.MIME_TYPE,"video/mp4");
   cv.put(android.provider.MediaStore.Video.Media.RELATIVE_PATH,"Movies/Nitivista");
   cv.put(android.provider.MediaStore.Video.Media.IS_PENDING,1);
   recUri=getContentResolver().insert(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,cv);
   recPfd=getContentResolver().openFileDescriptor(recUri,"rw");
   muxer=new android.media.MediaMuxer(recPfd.getFileDescriptor(),android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
   encDisp=android.opengl.EGL14.eglGetCurrentDisplay();
   android.opengl.EGLConfig[] cfg=new android.opengl.EGLConfig[1];int[] n=new int[1];
   android.opengl.EGL14.eglChooseConfig(encDisp,new int[]{android.opengl.EGL14.EGL_RENDERABLE_TYPE,android.opengl.EGL14.EGL_OPENGL_ES2_BIT,android.opengl.EGL14.EGL_RED_SIZE,8,android.opengl.EGL14.EGL_GREEN_SIZE,8,android.opengl.EGL14.EGL_BLUE_SIZE,8,android.opengl.EGL14.EGL_ALPHA_SIZE,8,0x3142,1,android.opengl.EGL14.EGL_NONE},0,cfg,0,1,n,0);
   if(n[0]<1)throw new RuntimeException("sin config EGL");
   encCtx=android.opengl.EGL14.eglCreateContext(encDisp,cfg[0],android.opengl.EGL14.eglGetCurrentContext(),new int[]{android.opengl.EGL14.EGL_CONTEXT_CLIENT_VERSION,2,android.opengl.EGL14.EGL_NONE},0);
   encSurf=android.opengl.EGL14.eglCreateWindowSurface(encDisp,cfg[0],inSurf,new int[]{android.opengl.EGL14.EGL_NONE},0);
   track=-1;started=false;recording=true;
   vTrack=-1;aTrack=-1;started=false;startAudio();say(T.t("Grabando"));showRec();
  }catch(Exception e){android.util.Log.e("Nitivista","grabacion",e);say(T.t("Error al grabar")+": "+e);releaseAll();}
 }
 void drain(boolean eos)throws Exception{
  android.media.MediaCodec.BufferInfo info=new android.media.MediaCodec.BufferInfo();int tries=0;
  while(true){
   int i=enc.dequeueOutputBuffer(info,eos?10000:0);
   if(i==android.media.MediaCodec.INFO_TRY_AGAIN_LATER){if(!eos||++tries>6)return;continue;}
   if(i==android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){synchronized(muxLock){vTrack=muxer.addTrack(enc.getOutputFormat());tryStart();}}
   else if(i>=0){
    if(started&&info.size>0&&(info.flags&android.media.MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0)synchronized(muxLock){muxer.writeSampleData(vTrack,enc.getOutputBuffer(i),info);}
    enc.releaseOutputBuffer(i,false);
    if((info.flags&android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0)return;
   }
  }
 }
 void stopRec(){
  if(!recording)return;recording=false;
  arun=false;if(athread!=null){try{athread.join(3000);}catch(Exception e){}athread=null;}try{enc.signalEndOfInputStream();drain(true);}catch(Exception e){}
  String p=recName;android.net.Uri u=recUri;releaseAll();
  if(u!=null){android.content.ContentValues cv=new android.content.ContentValues();cv.put(android.provider.MediaStore.Video.Media.IS_PENDING,0);
   try{getContentResolver().update(u,cv,null,null);}catch(Exception e){}}
  say(T.t("Guardado en")+": Movies/Nitivista/"+p);
 }
 void releaseAll(){
  try{if(enc!=null)enc.stop();}catch(Exception e){}
  try{if(enc!=null)enc.release();}catch(Exception e){}enc=null;
  try{if(muxer!=null){if(started)muxer.stop();muxer.release();}}catch(Exception e){}muxer=null;
  if(encSurf!=null){android.opengl.EGL14.eglDestroySurface(encDisp,encSurf);encSurf=null;}
  if(encCtx!=null){android.opengl.EGL14.eglDestroyContext(encDisp,encCtx);encCtx=null;}
  releaseAudio();if(inSurf!=null){inSurf.release();inSurf=null;}
  try{if(recPfd!=null)recPfd.close();}catch(Exception e){}recPfd=null;recUri=null;
  started=false;recording=false;hideRec();
 }
 void stopOverlay(){
  if(recording&&view!=null){view.queueEvent(()->stopRec());ui.postDelayed(()->stopOverlayNow(),800);}
  else stopOverlayNow();
 }
 void stopOverlayNow(){
 ui.removeCallbacks(guard);
 if(wm!=null)meter(false);
 hidePanel();
  MediaProjection p=projection;projection=null;
  if(display!=null){display.release();display=null;}
  if(view!=null){wm.removeView(view);view=null;}
  if(close!=null){wm.removeView(close);close=null;}
  if(surface!=null){surface.release();surface=null;}
  tex=null;
  if(p!=null)p.stop();
 }
 void stop(){stopOverlay();stopService(new Intent(this,CaptureService.class));}

 class Filter implements GLSurfaceView.Renderer{
  int prog,id;final float[] m=new float[16];
  final FloatBuffer quad=ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().put(new float[]{-1,-1,1,-1,-1,1,1,1});
  int shader(int type,String src){int s=GLES20.glCreateShader(type);GLES20.glShaderSource(s,src);GLES20.glCompileShader(s);return s;}
  public void onSurfaceCreated(GL10 g,EGLConfig c){
   prog=GLES20.glCreateProgram();
   GLES20.glAttachShader(prog,shader(GLES20.GL_VERTEX_SHADER,
    "attribute vec2 p;uniform mat4 m;varying vec2 v;void main(){gl_Position=vec4(p,0.,1.);v=(m*vec4(p*.5+.5,0.,1.)).xy;}"));
   String fs="#extension GL_OES_EGL_image_external : require\n"
    +"precision mediump float;varying highp vec2 v;uniform samplerExternalOES t;uniform vec2 d;uniform float lv,sh,sa,co,bl,so,ci,pr,or,sp,te,vi,ia,pt,fa;uniform vec2 res;"
    +"const vec3 L=vec3(.299,.587,.114);"
    +"vec3 s(float x,float y){return texture2D(t,v+d*vec2(x,y)).rgb;}"
    +"void main(){vec3 c=s(0.,0.);vec2 q=gl_FragCoord.xy/res;if(or>.5||(sp>.5&&q.x<.5)){gl_FragColor=vec4(c,1.);return;}"
    +"vec3 a=s(1.,0.),b=s(-1.,0.),e=s(0.,1.),f=s(0.,-1.);"
    +"vec3 mn=min(c,min(min(a,b),min(e,f))),mx=max(c,max(max(a,b),max(e,f)));"
    +"vec3 o=clamp(c+(4.*c-a-b-e-f)*sh*.5,mn,mx);"
    +"if(fa>1.5){"
    +"float sl=dot(c,L);"
    +"float sdl=abs(sl-dot(s(-1.,0.),L)),sdr=abs(sl-dot(s(1.,0.),L)),sdu=abs(sl-dot(s(0.,-1.),L)),sdd=abs(sl-dot(s(0.,1.),L));"
    +"float sv=max(sdl,sdr),shz=max(sdu,sdd);"
    +"if(max(sv,shz)>.06){"
    +"bool vt=sv>=shz;"
    +"float sg=vt?(sdl>sdr?-1.:1.):(sdu>sdd?-1.:1.);"
    +"float d0=vt?abs(sl-dot(s(sg,0.),L)):abs(sl-dot(s(0.,sg),L));"
    +"float th=.5*d0,eu=0.,ed=0.;"
    +"for(int q=1;q<=6;q++){"
    +"float fq=float(q);"
    +"float up1=vt?abs(dot(s(0.,-fq),L)-dot(s(sg,-fq),L)):abs(dot(s(-fq,0.),L)-dot(s(-fq,sg),L));"
    +"if(up1>th&&eu>fq-1.5)eu=fq;"
    +"float dn1=vt?abs(dot(s(0.,fq),L)-dot(s(sg,fq),L)):abs(dot(s(fq,0.),L)-dot(s(fq,sg),L));"
    +"if(dn1>th&&ed>fq-1.5)ed=fq;"
    +"}"
    +"float tt=eu+ed+1.;"
    +"float cv=.5*(1.-abs(eu-ed)/tt)*clamp((tt-1.)/3.,0.,1.);"
    +"o=mix(o,vt?s(sg,0.):s(0.,sg),cv);"
    +"}"
    +"}"
    +"if(fa>.5&&fa<1.5){float nw=dot(s(-1.,-1.),L),ne=dot(s(1.,-1.),L),sw=dot(s(-1.,1.),L),se=dot(s(1.,1.),L),cl=dot(c,L);"
    +"float lo=min(cl,min(min(nw,ne),min(sw,se))),hi=max(cl,max(max(nw,ne),max(sw,se)));"
    +"if(hi-lo>max(.04,hi*.125)&&hi-lo<.65){vec2 r=vec2((sw+se)-(nw+ne),(nw+sw)-(ne+se));"
    +"r=clamp(r/(min(abs(r.x),abs(r.y))+max((nw+ne+sw+se)*.03125,.0078125)),-8.,8.);"
    +"vec3 A=.5*(s(-r.x/6.,-r.y/6.)+s(r.x/6.,r.y/6.)),B=A*.5+.25*(s(-r.x*.5,-r.y*.5)+s(r.x*.5,r.y*.5));"
    +"float lb=dot(B,L);o=mix(o,(lb<lo||lb>hi)?A:B,.85);}}"
    +"if(ia>0.){"
    +"float l0=dot(c,L);float nn=0.;"
    +"if(lv<1.5){"
    +"vec4 u1=4.*(vec4(dot(s(-1.,-1.),L),dot(s(0.,-1.),L),dot(s(1.,-1.),L),dot(s(-1.,0.),L))-l0);"
    +"vec4 u2=4.*(vec4(dot(s(1.,0.),L),dot(s(-1.,1.),L),dot(s(0.,1.),L),dot(s(1.,1.),L))-l0);"
    +"vec4 h1_0_0=mat4(-1.386,-3.314,0.387,0.373,-1.101,-1.256,2.163,0.951,0.510,0.048,2.989,0.403,1.389,-2.447,-0.454,-0.123)*u1+mat4(-2.314,-0.188,1.122,-0.421,-2.074,0.795,1.030,1.087,-0.016,-0.941,0.711,5.788,-0.059,-0.920,-0.394,1.289)*u2;h1_0_0/=1.+abs(h1_0_0);"
    +"vec4 h1_0_1=mat4(-1.190,0.600,-1.157,-0.863,1.902,0.218,1.165,-0.243,0.841,1.126,1.130,0.155,2.094,1.495,3.516,-0.477)*u1+mat4(-1.811,0.460,-0.216,-3.800,1.106,-0.584,4.003,-0.246,-2.265,2.296,-0.831,0.551,3.254,-0.014,0.594,-3.505)*u2;h1_0_1/=1.+abs(h1_0_1);"
    +"nn=dot(h1_0_0,vec4(0.064,-0.033,0.036,0.026))+dot(h1_0_1,vec4(-0.043,-0.094,0.026,-0.029))+dot(u1,vec4(-0.004,0.019,-0.002,0.019))+dot(u2,vec4(0.015,-0.002,0.015,0.002));"
    +"}else if(lv<2.5){"
    +"vec4 u1=4.*(vec4(dot(s(-1.,-1.),L),dot(s(0.,-1.),L),dot(s(1.,-1.),L),dot(s(-1.,0.),L))-l0);"
    +"vec4 u2=4.*(vec4(dot(s(1.,0.),L),dot(s(-1.,1.),L),dot(s(0.,1.),L),dot(s(1.,1.),L))-l0);"
    +"vec4 u3=4.*(vec4(dot(s(0.,-2.),L),dot(s(-2.,0.),L),dot(s(2.,0.),L),dot(s(0.,2.),L))-l0);"
    +"vec4 h2_0_0=mat4(-1.0763,0.5028,-0.5483,-0.0200,1.8074,-1.5240,0.1041,0.1820,0.0518,0.2439,0.4022,-0.1638,0.9352,-0.4099,1.8021,-0.8934)*u1+mat4(-0.6966,0.1719,3.7220,-3.5268,0.1521,-0.4834,-0.7637,0.3714,0.1112,-1.0129,0.7186,-0.7248,1.2543,-0.7797,-0.0394,0.2738)*u2+mat4(0.3250,-0.1043,-0.2084,-0.1438,0.3639,-0.1565,-0.5703,-0.1185,-0.0477,-0.1562,0.3062,-0.2729,-0.0727,-1.1005,-0.0622,-0.0890)*u3;h2_0_0/=1.+abs(h2_0_0);"
    +"vec4 h2_0_1=mat4(0.0348,-0.5070,-0.2698,-0.0071,-0.3528,-0.1689,0.9369,2.8653,0.0328,0.2574,-0.2998,0.1531,-2.9164,-2.9179,0.4876,0.0697)*u1+mat4(-1.9470,-1.8478,0.6116,-0.2597,0.6610,0.3408,1.3955,0.0152,-1.4297,-1.2099,-9.1627,0.5962,0.4431,0.5754,1.4432,0.0713)*u2+mat4(-0.1734,-0.1421,-0.4277,0.4804,0.0315,-0.5512,-0.0105,0.0847,-0.1969,-0.0633,-0.0950,0.1537,-0.0986,-0.0812,4.2407,0.0905)*u3;h2_0_1/=1.+abs(h2_0_1);"
    +"vec4 h2_0_2=mat4(0.4178,0.0017,0.2048,-1.8725,-0.0661,-0.0023,3.1772,-1.0696,-0.2983,0.0006,0.3858,0.5485,0.1603,-0.0008,0.0101,10.0864)*u1+mat4(2.2175,0.0009,-0.2480,-1.2631,0.0536,0.0003,-0.2558,-1.5799,0.7073,-0.0008,1.6891,-1.4411,-0.5436,-0.0006,-0.5351,0.5725)*u2+mat4(0.2274,0.0011,0.7096,0.1717,0.3216,-0.0004,-0.0526,-4.3512,-0.0979,-0.0008,-0.0719,0.3407,0.0311,0.0010,-0.7577,0.2722)*u3;h2_0_2/=1.+abs(h2_0_2);"
    +"vec4 h2_0_3=mat4(-0.0339,0.2942,0.0785,0.0016,1.6950,-0.5902,4.6619,-0.0010,-0.2501,1.2520,0.1819,-0.0011,0.1676,0.9432,-0.6492,-0.0010)*u1+mat4(0.1900,-0.6123,4.2544,0.0025,0.2775,-0.9456,0.4099,-0.0007,0.5001,1.1476,-1.1992,0.0003,0.0884,-0.0252,0.2952,-0.0009)*u2+mat4(-0.0094,-0.1234,-3.3221,0.0011,-0.0479,0.1973,0.2067,0.0001,0.2512,0.0146,-3.0293,-0.0011,0.3493,0.3134,0.3989,0.0012)*u3;h2_0_3/=1.+abs(h2_0_3);"
    +"nn=dot(h2_0_0,vec4(-0.0485,-0.0614,-0.0262,-0.0919))+dot(h2_0_1,vec4(0.0778,-0.0742,-0.0192,0.0917))+dot(h2_0_2,vec4(-0.0852,-0.0001,-0.0238,0.0163))+dot(h2_0_3,vec4(-0.1057,-0.0385,0.0189,-0.0001))+dot(u1,vec4(-0.0028,0.0217,0.0013,0.0251))+dot(u2,vec4(0.0191,-0.0071,0.0254,-0.0017))+dot(u3,vec4(-0.0006,-0.0031,-0.0001,-0.0031));"
    +"}"
    +"/*A*/else{"
    +"vec4 u1=4.*(vec4(dot(s(-1.,-1.),L),dot(s(0.,-1.),L),dot(s(1.,-1.),L),dot(s(-1.,0.),L))-l0);"
    +"vec4 u2=4.*(vec4(dot(s(1.,0.),L),dot(s(-1.,1.),L),dot(s(0.,1.),L),dot(s(1.,1.),L))-l0);"
    +"vec4 u3=4.*(vec4(dot(s(0.,-2.),L),dot(s(-2.,0.),L),dot(s(2.,0.),L),dot(s(0.,2.),L))-l0);"
    +"vec4 u4=4.*(vec4(dot(s(-2.,-2.),L),dot(s(-1.,-2.),L),dot(s(1.,-2.),L),dot(s(2.,-2.),L))-l0);"
    +"vec4 u5=4.*(vec4(dot(s(-2.,-1.),L),dot(s(2.,-1.),L),dot(s(-2.,1.),L),dot(s(2.,1.),L))-l0);"
    +"vec4 u6=4.*(vec4(dot(s(-2.,2.),L),dot(s(-1.,2.),L),dot(s(1.,2.),L),dot(s(2.,2.),L))-l0);"
    +"vec4 h3_0_0=mat4(-0.0054,-1.8334,0.1542,-0.0189,2.5560,0.4365,0.7815,0.5425,0.5170,0.0966,-0.0996,-0.5505,-0.2237,1.2304,0.7061,2.9231)*u1+mat4(-0.3502,2.9058,1.3587,1.6313,0.2866,-0.2175,-0.0761,0.2456,0.6173,2.8156,1.2446,0.1833,0.1669,-4.5677,-0.5406,-0.2279)*u2+mat4(0.5391,-0.1493,-0.4529,-0.0352,0.3188,-1.0815,0.5061,0.4047,0.0506,-0.7706,0.1791,-0.0353,0.1423,-0.9955,0.3367,0.0204)*u3+mat4(-0.0501,0.1676,-0.0465,-0.1398,0.1724,0.3246,0.2710,0.1025,0.0095,0.1548,0.2024,0.2165,-0.2157,-0.1785,-0.0060,-0.1524)*u4+mat4(-0.1207,0.6006,-0.2926,0.1249,0.0668,0.1287,-0.1917,0.1713,-0.1281,0.8597,-0.3964,-0.0673,0.0649,0.9971,-0.1752,0.0986)*u5+mat4(-0.0790,-0.5802,0.1711,-0.1222,0.0283,0.4227,-0.2691,0.0553,0.0848,1.1485,-0.1138,0.0439,-0.1323,-0.0978,0.0791,-0.0947)*u6;h3_0_0/=1.+abs(h3_0_0);"
    +"vec4 h3_0_1=mat4(-0.7339,-0.2442,-0.2366,-0.9067,1.4927,-0.0349,0.2092,-0.8008,-1.0701,-0.0438,-0.4397,1.5039,-0.1747,-0.2156,-0.3883,0.7521)*u1+mat4(0.9549,-0.4342,-2.0669,-1.7910,-0.3753,1.1714,-0.3517,-1.5459,-4.8397,2.9436,0.1939,0.8261,-0.1327,-0.0254,-0.1518,-0.3733)*u2+mat4(-0.0715,0.0089,-0.1168,-0.1252,0.6136,-0.0209,-0.3475,-0.1442,0.5137,0.0400,-0.8109,-0.0034,5.1527,-2.1138,-0.0428,0.6662)*u3+mat4(0.0473,-0.0340,0.0483,0.0714,0.1271,0.1057,0.0622,0.1214,0.6431,0.0057,-0.1023,-0.4782,-0.1545,-0.0118,0.2170,0.1446)*u4+mat4(-0.2538,0.2208,0.0691,0.2668,-0.2874,0.0694,-0.0741,-0.2722,0.3966,-0.8605,0.0858,0.1749,0.0629,-0.2969,-0.1060,0.0628)*u5+mat4(-0.3452,0.3942,0.0388,0.1545,1.8353,-0.7445,0.0083,-0.2943,-0.1686,0.2667,-0.0553,-0.3761,-0.0805,0.1261,0.1685,0.2034)*u6;h3_0_1/=1.+abs(h3_0_1);"
    +"vec4 h3_0_2=mat4(-0.0280,-0.3680,0.3296,-2.7886,0.2050,-0.1723,-0.4474,-1.4556,0.7876,-0.5864,1.1996,-0.1838,0.0523,0.5024,0.6222,-1.6484)*u1+mat4(-4.1863,0.5701,-0.6520,0.5810,0.2364,-0.5586,-0.2314,0.0301,-0.0934,-2.7155,0.7867,0.3346,0.2339,-0.4323,0.6974,-0.1715)*u2+mat4(0.0239,-0.3543,0.9738,0.9357,-0.4280,-0.4398,0.0060,1.0920,2.3798,-0.0366,-0.9136,-0.0643,0.1393,-0.0140,-0.4604,0.1842)*u3+mat4(-0.0191,-0.0260,0.0482,-0.3109,-0.0855,0.0979,-0.5866,1.3754,0.1618,0.1296,-0.5226,-0.0784,-0.0557,0.0989,-0.1937,-0.0062)*u4+mat4(0.2170,0.2439,0.0637,1.3442,-0.4781,-0.0948,0.5454,0.0022,0.1657,0.1864,0.1780,-0.2409,-0.0810,0.0234,0.4253,-0.0858)*u5+mat4(-0.0196,0.1641,-0.1812,0.1415,-0.2052,0.0390,0.2727,-0.2548,0.4957,-0.1895,0.0171,-0.1963,-0.2150,0.1855,-0.1327,0.0800)*u6;h3_0_2/=1.+abs(h3_0_2);"
    +"vec4 h3_0_3=mat4(-0.4117,-0.6217,7.2794,-6.4678,0.7629,1.5163,-3.8233,7.0676,-0.0865,-2.3578,-0.4862,-4.1357,0.9965,3.2819,-8.9796,0.6929)*u1+mat4(0.4390,2.9369,-0.3368,0.2366,-0.1042,-4.3195,6.8892,5.8076,0.2736,2.8522,-3.4804,-4.9066,0.1562,-1.6258,-1.5361,3.5663)*u2+mat4(-0.2092,0.0654,0.6152,-1.7371,-0.3643,-1.9821,1.0361,0.7517,-0.1575,-1.5463,0.6026,0.3973,-0.0070,-0.7000,0.2793,2.8456)*u3+mat4(0.0332,-0.2601,0.6414,-0.3852,-0.0445,-0.1851,-2.0520,0.7733,-0.0570,0.0106,0.1385,0.1095,-0.0695,0.1149,0.1193,0.2545)*u4+mat4(0.0479,0.8603,-0.2869,1.5409,0.2419,0.8225,-1.1661,0.2484,-0.0228,1.8395,-0.1917,-2.5374,0.1279,1.0817,-0.5508,-0.9735)*u5+mat4(-0.0691,-0.3422,-0.1622,1.1324,0.1716,1.0491,-1.3328,-2.2959,0.0003,0.5998,0.9398,-1.1005,-0.0648,-0.5713,0.0029,0.5180)*u6;h3_0_3/=1.+abs(h3_0_3);"
    +"vec4 h3_1_0=mat4(-0.1811,-0.0101,0.0747,0.5946,0.5648,0.0081,-0.3324,-0.1296,0.6830,-0.0154,0.2033,-0.2663,-0.2926,-0.0156,0.1350,-0.2456)*h3_0_0+mat4(-0.1234,-0.0012,-0.1549,0.0107,-0.2865,-0.0028,-0.2406,0.1070,0.1226,0.0174,0.1690,-0.5052,-0.5288,0.0159,-0.1009,0.3061)*h3_0_1+mat4(0.3978,-0.0067,0.1367,-0.2961,0.1600,0.0176,-0.1048,0.2148,0.7466,0.0002,-0.0877,-0.1939,0.2897,0.0022,0.1917,-0.1660)*h3_0_2+mat4(0.4680,0.0012,0.2500,-0.1286,1.0587,0.0085,0.1136,0.0920,0.2235,-0.0034,-0.3561,0.5439,0.0707,-0.0031,-0.3261,0.5158)*h3_0_3;h3_1_0/=1.+abs(h3_1_0);"
    +"vec4 h3_1_1=mat4(-0.5299,0.1880,0.0088,0.0076,-0.1672,-0.0669,-0.0080,-0.0067,-0.6313,0.3754,0.0151,0.0163,0.9152,0.1830,0.0139,0.0129)*h3_0_0+mat4(0.2652,-0.0990,0.0013,0.0008,0.4576,-0.1699,0.0033,0.0030,0.3649,0.3789,-0.0155,-0.0143,0.4147,-0.1408,-0.0138,-0.0154)*h3_0_1+mat4(-0.1448,0.1949,0.0060,0.0069,-0.7791,0.3602,-0.0155,-0.0141,-0.3712,0.0922,0.0011,0.0018,-0.1998,0.1502,-0.0022,-0.0024)*h3_0_2+mat4(-0.1250,0.1991,-0.0008,-0.0018,0.0982,-0.0215,-0.0079,-0.0065,-0.0065,-0.3640,0.0033,0.0028,-0.0961,0.4084,0.0028,0.0037)*h3_0_3;h3_1_1/=1.+abs(h3_1_1);"
    +"vec4 h3_1_2=mat4(0.0101,-0.4643,-0.0080,-0.6134,-0.0079,-0.0040,0.0066,-0.2948,0.0183,0.3552,-0.0129,0.7583,0.0157,-0.4294,-0.0135,-0.6139)*h3_0_0+mat4(-0.0001,-0.0470,0.0009,-0.1275,0.0012,-0.1896,-0.0005,-0.3123,-0.0180,-0.1187,0.0115,-0.0749,-0.0162,-0.2809,0.0141,-0.4829)*h3_0_1+mat4(0.0065,0.1548,-0.0058,0.3326,-0.0198,-0.1767,0.0142,-0.3568,-0.0001,0.3546,0.0006,0.1089,-0.0032,0.1157,0.0013,0.6238)*h3_0_2+mat4(-0.0046,-0.1178,-0.0018,1.0739,-0.0093,-0.0248,0.0076,0.3840,0.0029,0.3748,-0.0024,0.1031,0.0036,-0.4220,-0.0031,-0.1289)*h3_0_3;h3_1_2/=1.+abs(h3_1_2);"
    +"vec4 h3_1_3=mat4(-0.0150,-0.9791,-0.1788,0.0046,0.1756,0.1669,0.0254,-0.0014,-1.1278,0.4820,-0.4696,0.0062,-0.1996,0.6703,0.4889,0.0039)*h3_0_0+mat4(0.3218,0.0663,0.1026,-0.0015,0.6229,-0.1169,0.2409,-0.0004,-0.7412,0.9044,0.1601,-0.0059,0.7263,-0.1115,0.1267,-0.0049)*h3_0_1+mat4(-0.6960,0.3945,-0.0877,0.0046,-0.6792,-0.4691,-0.3876,-0.0070,-0.8812,0.5191,-0.3140,-0.0014,-0.1513,0.1999,-0.1157,-0.0009)*h3_0_2+mat4(1.0707,0.1372,-0.0495,-0.0004,-0.2013,-0.1106,0.0449,-0.0025,0.1950,-0.0860,-0.4708,0.0012,-0.1510,-0.0451,-0.4992,0.0017)*h3_0_3;h3_1_3/=1.+abs(h3_1_3);"
    +"nn=dot(h3_1_0,vec4(-0.0508,0.0176,-0.0838,0.1841))+dot(h3_1_1,vec4(-0.1317,-0.2401,-0.0156,-0.0147))+dot(h3_1_2,vec4(-0.0186,-0.2239,0.0136,0.0987))+dot(h3_1_3,vec4(-0.0833,0.1094,0.2344,-0.0054))+dot(u1,vec4(-0.0028,0.0179,0.0008,0.0198))+dot(u2,vec4(0.0140,-0.0030,0.0125,0.0041))+dot(u3,vec4(-0.0027,-0.0029,-0.0018,0.0003))+dot(u4,vec4(0.0009,-0.0024,-0.0023,0.0015))+dot(u5,vec4(-0.0016,-0.0008,-0.0024,-0.0022))+dot(u6,vec4(0.0013,-0.0003,-0.0032,0.0019));"
    +"}/*B*/"
    +"float txt=smoothstep(.6,.95,dot(mx-mn,L));o=clamp(o+nn*ia*(1.-txt),mn-.02,mx+.02);"
    +"}"
    +"if(pr>0.||bl>0.){"
    +"vec3 g=s(10.,0.),h=s(-10.,0.),i=s(0.,10.),j=s(0.,-10.),k=s(6.,6.),m=s(-6.,6.),n=s(6.,-6.),p=s(-6.,-6.);"
    +"vec3 av=(g+h+i+j+k+m+n+p)/8.;"
    +"o+=clamp(dot(c-av,L),-.2,.2)*pr;"
    +"vec3 z=vec3(.65);vec3 glow=(max(g-z,0.)+max(h-z,0.)+max(i-z,0.)+max(j-z,0.)+max(k-z,0.)+max(m-z,0.)+max(n-z,0.)+max(p-z,0.))/8.;"
    +"o+=glow*bl*(1.-clamp(o,0.,1.));}"
    +"o=clamp(o,0.,1.);float l=dot(o,L);o+=so*(1.-l)*(1.-l)*o;"
    +"o=mix(vec3(dot(o,L)),o,sa);o=clamp(o,0.,1.);if(pt>.5&&co>1.)o=mix(o,o*o*(3.-2.*o),(co-1.)*2.);else o=clamp((o-.5)*co+.5,0.,1.);"
    +"vec3 cine=o*o*(3.-2.*o)*mix(vec3(.92,1.,1.08),vec3(1.08,1.,.92),dot(o,L));"

    +"vec3 r=mix(o,cine,ci)*vec3(1.+te*.12,1.,1.-te*.12);if(pt>.5){float lc=dot(c,L),lo=dot(r,L);r=clamp(r+clamp(lo,lc*.85,1.-(1.-lc)*.7)-lo,0.,1.);}r*=1.-vi*smoothstep(.35,.75,length(q-.5));"
    +"gl_FragColor=vec4(r,1.);}";
   int frag=shader(GLES20.GL_FRAGMENT_SHADER,fs);GLES20.glAttachShader(prog,frag);
   GLES20.glLinkProgram(prog);
   setup(fs);
   int[] ok=new int[1];GLES20.glGetProgramiv(prog,GLES20.GL_LINK_STATUS,ok,0);
   if(ok[0]==0){GLES20.glDetachShader(prog,frag);GLES20.glAttachShader(prog,shader(GLES20.GL_FRAGMENT_SHADER,fs.replaceAll("(?s)/\\*A\\*/.*/\\*B\\*/","")));GLES20.glLinkProgram(prog);}
   int[] ids=new int[1];GLES20.glGenTextures(1,ids,0);id=ids[0];
   GLES20.glBindTexture(36197,id);
   GLES20.glTexParameteri(36197,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
   GLES20.glTexParameteri(36197,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
   GLES20.glTexParameteri(36197,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
   SurfaceTexture st=new SurfaceTexture(id);st.setDefaultBufferSize(w,h);
   GLSurfaceView owner=view;
   st.setOnFrameAvailableListener(x->{frames++;fresh.incrementAndGet();if(owner!=null)owner.requestRender();if(!ready&&view==owner){ready=true;alpha();}},ui);
   ui.post(()->{
    if(projection==null||view!=owner)return;
    tex=st;surface=new Surface(st);
    if(display==null)display=projection.createVirtualDisplay("filtro",w,h,getResources().getDisplayMetrics().densityDpi,
      DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,surface,null,null);
    else display.setSurface(surface);
   });
   current=st;
  }
  SurfaceTexture current;
  public void onSurfaceChanged(GL10 g,int a,int b){GLES20.glViewport(0,0,a,b);}
   int cp,fgProg,copy,motion,interp,fbo,tw,th,cur;long stamp;boolean have,pending;
   final int[] tx=new int[4];final float[] one={1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
   final java.util.concurrent.atomic.AtomicInteger fresh=new java.util.concurrent.atomic.AtomicInteger();
   final Runnable real=()->{if(view!=null)view.requestRender();};
   int link(String f){
    int p=GLES20.glCreateProgram();
    GLES20.glAttachShader(p,shader(GLES20.GL_VERTEX_SHADER,VS));GLES20.glAttachShader(p,shader(GLES20.GL_FRAGMENT_SHADER,f));
    GLES20.glLinkProgram(p);int[] ok=new int[1];GLES20.glGetProgramiv(p,GLES20.GL_LINK_STATUS,ok,0);return ok[0]==0?0:p;
   }
   static final String VS="attribute vec2 p;uniform mat4 m;varying vec2 v;void main(){gl_Position=vec4(p,0.,1.);v=(m*vec4(p*.5+.5,0.,1.)).xy;}";
   static final String HEAD="precision mediump float;varying highp vec2 v;uniform sampler2D a,b,f;uniform vec2 d;const vec3 L=vec3(.299,.587,.114);";
   void setup(String fs){
    String two=fs.replaceAll("#extension[^\n]*\n","").replace("samplerExternalOES","sampler2D");
    fgProg=link(two);if(fgProg==0)fgProg=link(two.replaceAll("(?s)/\\*A\\*/.*/\\*B\\*/",""));
    copy=link("#extension GL_OES_EGL_image_external : require\nprecision mediump float;varying highp vec2 v;uniform samplerExternalOES a;void main(){gl_FragColor=texture2D(a,v);}");
    motion=link(HEAD+"float g(sampler2D s,vec2 p){return dot(texture2D(s,p).rgb,L);}"
     +"void main(){float best=9.;vec2 bm=vec2(0.);for(int y=-4;y<=4;y++)for(int x=-4;x<=4;x++){vec2 m=vec2(float(x),float(y)),q=v+m*d;"
     +"float e=abs(g(b,v)-g(a,q));"
     +"e+=abs(g(b,v+vec2(d.x*.6,0.))-g(a,q+vec2(d.x*.6,0.)))+abs(g(b,v-vec2(d.x*.6,0.))-g(a,q-vec2(d.x*.6,0.)));"
     +"e+=abs(g(b,v+vec2(0.,d.y*.6))-g(a,q+vec2(0.,d.y*.6)))+abs(g(b,v-vec2(0.,d.y*.6))-g(a,q-vec2(0.,d.y*.6)));"
     +"e+=length(m)*.004;if(e<best){best=e;bm=m;}}gl_FragColor=vec4(bm/8.+.5,0.,1.);}");
    interp=link(HEAD+"void main(){vec2 m=(texture2D(f,v).rg-.5)*8.*d;vec3 c=texture2D(b,v).rgb,p=texture2D(a,v+m*.5).rgb,n=texture2D(b,v-m*.5).rgb;"
     +"vec3 o=mix((p+n)*.5,c,smoothstep(.12,.3,length(p-n)));"
     +"if(length(c-texture2D(a,v).rgb)<.03)o=c;gl_FragColor=vec4(o,1.);}");
    GLES20.glGenTextures(4,tx,0);int[] fb=new int[1];GLES20.glGenFramebuffers(1,fb,0);fbo=fb[0];tw=0;have=false;pending=false;
   }
   void alloc(){
    tw=w;th=h;have=false;
    for(int i=0;i<4;i++){
     GLES20.glBindTexture(3553,tx[i]);
     GLES20.glTexImage2D(3553,0,6408,i==2?tw/8:tw,i==2?th/8:th,0,6408,5121,null);
     for(int k=10240;k<=10241;k++)GLES20.glTexParameteri(3553,k,9729);
     for(int k=10242;k<=10243;k++)GLES20.glTexParameteri(3553,k,33071);
    }
   }
   void pass(int p,int out,int ow,int oh,int target,int ta,int tb,int tf,float[] mat,float dx,float dy){
    GLES20.glBindFramebuffer(36160,fbo);GLES20.glFramebufferTexture2D(36160,36064,3553,out,0);GLES20.glViewport(0,0,ow,oh);
    cp=p;GLES20.glUseProgram(p);
    int[] t={ta,tb,tf};String[] n={"a","b","f"};
    for(int i=2;i>=0;i--){GLES20.glActiveTexture(33984+i);GLES20.glBindTexture(i==0?target:3553,t[i]);GLES20.glUniform1i(u(n[i]),i);}
    int q=GLES20.glGetAttribLocation(p,"p");quad.position(0);GLES20.glEnableVertexAttribArray(q);GLES20.glVertexAttribPointer(q,2,GLES20.GL_FLOAT,false,0,quad);
    GLES20.glUniformMatrix4fv(u("m"),1,false,mat,0);GLES20.glUniform2f(u("d"),dx,dy);
    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);
   }
   void recFrame(int program,int target,int tex,float[] mat){
    if(encSurf==null)return;
    android.opengl.EGLDisplay ed=android.opengl.EGL14.eglGetCurrentDisplay();
    android.opengl.EGLSurface pd=android.opengl.EGL14.eglGetCurrentSurface(android.opengl.EGL14.EGL_DRAW);
    android.opengl.EGLSurface pr=android.opengl.EGL14.eglGetCurrentSurface(android.opengl.EGL14.EGL_READ);
    android.opengl.EGLContext pc=android.opengl.EGL14.eglGetCurrentContext();
    android.opengl.EGL14.eglMakeCurrent(encDisp,encSurf,encSurf,encCtx);
    GLES20.glViewport(0,0,encW,encH);
    paint(program,target,tex,mat);
    android.opengl.EGLExt.eglPresentationTimeANDROID(encDisp,encSurf,System.nanoTime());
    android.opengl.EGL14.eglSwapBuffers(encDisp,encSurf);
    android.opengl.EGL14.eglMakeCurrent(ed,pd,pr,pc);
    try{drain(false);}catch(Exception e){}
   }
   void screen(int program,int target,int tex,float[] mat){
    GLES20.glBindFramebuffer(36160,0);GLES20.glViewport(0,0,view.getWidth(),view.getHeight());shown++;paint(program,target,tex,mat);if(recording)recFrame(program,target,tex,mat);
   }
   public void onDrawFrame(GL10 g){
    boolean nu=fresh.getAndSet(0)>0;
    if(nu){current.updateTexImage();current.getTransformMatrix(m);}
    if(!gen||fgProg==0||copy==0||motion==0||interp==0){have=false;pending=false;screen(prog,36197,id,m);return;}
    if(tw!=w||th!=h)alloc();
    if(!nu){if(have){pending=false;screen(fgProg,3553,tx[cur],one);}else screen(prog,36197,id,m);return;}
    long now=current.getTimestamp(),gap=(now-stamp)/1000000;stamp=now;
    ui.removeCallbacks(real);
    int old=cur;cur=1-cur;
    pass(copy,tx[cur],tw,th,36197,id,0,0,m,0,0);
    if(have&&gap>=25&&gap<=80){
     pass(motion,tx[2],tw/8,th/8,3553,tx[old],tx[cur],0,one,8f/tw,8f/th);
     pass(interp,tx[3],tw,th,3553,tx[old],tx[cur],tx[2],one,8f/tw,8f/th);
     screen(fgProg,3553,tx[3],one);pending=true;ui.postDelayed(real,gap/2);
    }else screen(fgProg,3553,tx[cur],one);
    have=true;
   }

  void paint(int program,int target,int tex,float[] mat){
   cp=program;android.opengl.GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(target,tex);
   GLES20.glUseProgram(cp);
   int p=GLES20.glGetAttribLocation(cp,"p");quad.position(0);
   GLES20.glEnableVertexAttribArray(p);GLES20.glVertexAttribPointer(p,2,GLES20.GL_FLOAT,false,0,quad);
   GLES20.glUniformMatrix4fv(u("m"),1,false,mat,0);
   GLES20.glUniform2f(u("d"),1f/w,1f/h);
   int[] x=val;GLES20.glUniform1f(u("sh"),x[0]/100f);GLES20.glUniform1f(u("sa"),.5f+x[1]/100f);GLES20.glUniform1f(u("co"),.75f+x[2]/200f);GLES20.glUniform1f(u("bl"),x[3]/100f);GLES20.glUniform1f(u("so"),(x[4]-50)/100f);GLES20.glUniform1f(u("ci"),x[5]/100f);GLES20.glUniform1f(u("pr"),x[6]/100f);GLES20.glUniform1f(u("pt"),safe?1:0);GLES20.glUniform1f(u("fa"),smaa?2:(fxaa?1:0));GLES20.glUniform1f(u("lv"),level);GLES20.glUniform1f(u("ia"),ai?x[9]/100f:0f);GLES20.glUniform1f(u("or"),original?1:0);GLES20.glUniform1f(u("sp"),split?1:0);GLES20.glUniform1f(u("te"),(x[7]-50)/50f);GLES20.glUniform1f(u("vi"),x[8]/100f);GLES20.glUniform2f(u("res"),view.getWidth(),view.getHeight());
   GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);
  }
  int u(String n){return GLES20.glGetUniformLocation(cp,n);}
 }
}
