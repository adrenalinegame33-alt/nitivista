package com.nitivista.app;
import android.app.*;
import android.content.Intent;
import android.media.projection.*;
import android.os.IBinder;
public class CaptureService extends Service{
 public IBinder onBind(Intent i){return null;}
 public int onStartCommand(Intent i,int f,int id){
  getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("c","Filtro",NotificationManager.IMPORTANCE_LOW));
  startForeground(1,new Notification.Builder(this,"c").setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle("Nitivista activo").build(),32);
  MediaProjection p=getSystemService(MediaProjectionManager.class).getMediaProjection(i.getIntExtra("code",0),i.getParcelableExtra("data",Intent.class));
  if(OverlayService.self!=null&&p!=null)OverlayService.self.start(p);else stopSelf();
  return START_NOT_STICKY;
 }
}
