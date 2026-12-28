package com.nitivista.app;
import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.*;

public class MainActivity extends Activity{
 LinearLayout box;
 protected void onCreate(Bundle b){super.onCreate(b);draw();}
 void draw(){
  android.content.SharedPreferences p=getSharedPreferences("f",0);
  box=new LinearLayout(this);box.setOrientation(1);box.setPadding(48,120,48,48);box.setGravity(1);
  ImageView img=new ImageView(this);img.setImageResource(R.drawable.icon);box.addView(img,520,520);
  text("Nitivista",30,0xFFFFFFFF);text(T.t("Elige la ranura de tu juego"),15,0xFF9FB3C8);
  int act=p.getInt("slot",0);
  for(int i=0;i<6;i++){final int k=i;
   button((i==act?"✔  ":"")+p.getString("n"+i,T.t("Juego ")+(i+1)),i==act?accent():0xFF1F2A3A,()->{p.edit().putInt("slot",k).apply();if(OverlayService.self!=null)OverlayService.self.load();draw();});}
  button(T.t("✎  Cambiar nombre de la ranura"),0xFF1F2A3A,()->{
   EditText e=new EditText(this);e.setText(p.getString("n"+act,""));
   new android.app.AlertDialog.Builder(this).setTitle(T.t("Nombre del juego")).setView(e)
    .setPositiveButton(T.t("Guardar"),(d,w)->{p.edit().putString("n"+act,e.getText().toString()).apply();draw();}).show();});
  button(T.t("Guía de permisos"),0xFF1F2A3A,()->new android.app.AlertDialog.Builder(this).setMessage(T.t("1. Activa la accesibilidad de Nitivista.\n2. Si sale acceso negado: Ajustes > Aplicaciones > Nitivista > ⋮ > Permitir ajustes restringidos.\n3. Toca Iniciar y elige UNA SOLA APP.\n4. Para grabar sonido: Ajustes > Aplicaciones > Nitivista > Permisos > Micrófono.")).setPositiveButton("OK",null).show());
  button(T.t("1. Activar accesibilidad"),accent(),()->startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
  button(T.t("2. Iniciar (elige UNA SOLA APP)"),0xFF7B3FF2,()->{
   if(OverlayService.self==null){Toast.makeText(this,T.t("Primero activa la accesibilidad"),1).show();return;}
   startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(),1);});
  button(T.t("Detener"),0xFF8B2F3C,()->{if(OverlayService.self!=null)OverlayService.self.stop();});
  int tm=p.getInt("tm",0);
  button(T.t("Tema")+": "+T.t(tm==0?"Sistema":tm==1?"Claro":"Oscuro"),0xFF1F2A3A,()->{p.edit().putInt("tm",(tm+1)%3).apply();draw();});
  button(T.t("Cambiar color"),accent(),()->{p.edit().putInt("ac",(p.getInt("ac",0)+1)%4).apply();draw();});
  ScrollView s=new ScrollView(this);s.setBackgroundColor(dark(this)?0xFF0B111B:0xFFF2F5FA);s.setFillViewport(true);s.addView(box);setContentView(s);
 }
 static boolean dark(android.content.Context c){
  int m=c.getSharedPreferences("f",0).getInt("tm",0);
  return m==2||(m==0&&(c.getResources().getConfiguration().uiMode&48)==32);}
 static final int[] ACC={0xFF00A884,0xFF2D5BFF,0xFF7B3FF2,0xFFE0662F};
 int accent(){return ACC[getSharedPreferences("f",0).getInt("ac",0)%4];}
 void text(String t,int size,int color){TextView v=new TextView(this);v.setText(t);v.setTextSize(size);v.setTextColor(dark(this)?color:0xFF17202E);v.setGravity(1);box.addView(v);}
 void button(String t,int color,Runnable r){
  Button x=new Button(this);x.setText(t);x.setAllCaps(false);x.setTextColor(0xFFFFFFFF);
  android.graphics.drawable.GradientDrawable g=new android.graphics.drawable.GradientDrawable();g.setColor(color);g.setCornerRadius(36);x.setBackground(g);
  x.setOnClickListener(v->r.run());LinearLayout.LayoutParams l=new LinearLayout.LayoutParams(-1,-2);l.topMargin=20;box.addView(x,l);
 }
 protected void onActivityResult(int q,int res,Intent data){
  if(q==1&&res==RESULT_OK)startForegroundService(new Intent(this,CaptureService.class).putExtra("code",res).putExtra("data",data));
 }
}
