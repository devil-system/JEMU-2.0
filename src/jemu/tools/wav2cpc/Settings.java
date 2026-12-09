package jemu.tools.wav2cpc;
final class Settings {
 static final String WINDOW_POS_X="WAV2CPC_WINDOW_X",WINDOW_POS_Y="WAV2CPC_WINDOW_Y",STYLE="WAV2CPC_STYLE";
 static void set(String key,String value){jemu.ui.Settings.set(key,value);}static int getInt(String key,int value){return jemu.ui.Settings.getInt(key,value);}
}
