package jemu.ui;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.util.Arrays;
import java.util.Properties;

public class Settings {
  static int tried;
  
  public static void resetSettings() {
    while (file.exists()) {
      try {
        file.delete();
        Thread.sleep(100L);
        tried++;
        if (tried > 10) {
          System.out.println("Clearing the config failed...");
          return;
        } 
      } catch (Exception e) {
        e.printStackTrace();
      } 
    } 
  }
  
  private static File file = new File("./jemu.ini");
  
  private static final Settings instance = new Settings();
  
  private final Properties props = new Properties();
  
  
  private Settings() {
    try {
      if (System.getSecurityManager() != null)
        System.getSecurityManager().checkRead(file.getAbsolutePath()); 
      this.props.load(new FileInputStream(file));
      System.out.println("loaded " + this.props.size() + " user settings");
    } catch (Throwable t) {
      System.out.println("can't load user settings (" + t.getMessage() + ")");
    } 
  }
  
  public static boolean getBoolean(String key, boolean defaultValue) {
    String value = instance.props.getProperty(key);
    if (value == null)
      return defaultValue; 
    return value.equals("true");
  }
  
  public static int getInt(String key, int defaultValue) {
    String value = instance.props.getProperty(key);
    if (value == null)
      return defaultValue; 
    return Integer.parseInt(value);
  }
  
  public static void setBoolean(String key, boolean value) {
    instance.props.setProperty(key, value ? "true" : "false");
    save();
  }
  
  public static String get(String key, String defaultValue) {
    String value = instance.props.getProperty(key);
    if (value == null)
      return defaultValue; 
    return value;
  }
  
  public static void set(String key, String value) {
    if (value.equals(get(key, null)))
      return; 
    instance.props.setProperty(key, value);
    save();
  }
  
  private static void save() {
    try {
      File f = new File("./");
      if (System.getSecurityManager() != null)
        System.getSecurityManager().checkWrite(file.getAbsolutePath()); 
      FileOutputStream fos = new FileOutputStream(file);
      instance.props.store(fos, "[Settings]");
      fos.close();
      StringBuilder contents = new StringBuilder();
      BufferedReader reader = null;
      FileReader fre = new FileReader(file);
      reader = new BufferedReader(fre);
      String text = null;
      while ((text = reader.readLine()) != null)
        contents.append(text).append(System.getProperty("line.separator")); 
      reader.close();
      fre.close();
      String result = contents.toString();
      String[] res = result.split("\n");
      Arrays.sort((Object[])res);
      BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(file));
      for (int i = 0; i < res.length; i++)
        bos.write((res[i] + '\n').getBytes("UTF-8")); 
      bos.close();
    } catch (Throwable t) {
      System.out.println("can't save user settings (" + t.getMessage() + ")");
    } 
  }
}
