package jemu.tools.sid2cpc;
/** Converter settings use JEMU's portable jemu.ini, rather than OS registry preferences. */
final class StudioSettings {
 private String key(String name){return "SID2CPC_"+name;}
 String get(String name,String fallback){return jemu.ui.Settings.get(key(name),fallback);}
 int getInt(String name,int fallback){try{return Integer.parseInt(get(name,Integer.toString(fallback)));}catch(NumberFormatException e){return fallback;}}
 boolean getBoolean(String name,boolean fallback){return Boolean.parseBoolean(get(name,Boolean.toString(fallback)));}
 void put(String name,String value){jemu.ui.Settings.set(key(name),value);}
 void putInt(String name,int value){put(name,Integer.toString(value));}
 void putBoolean(String name,boolean value){put(name,Boolean.toString(value));}
}
