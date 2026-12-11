package jemu.ui;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import jemu.core.device.*;
import jemu.util.*;

/** Select external system/expansion ROMs without renaming or copying firmware. */
final class RomSelectorDialog extends JDialog {
    private final EmulatorMenuHost host;
    private final String model;
    private final List<RomOverrides.Slot> slots;
    private final Map<String,String> selected;
    private final Table data=new Table();
    private final JTable table=new JTable(data);
    private final JLabel details=new JLabel(" ");
    private final JButton choose=new JButton("Choose ROM..."),reset=new JButton("Reset selected to default");
    static String model(EmulatorMenuHost host){Computer c=host.getComputer();return c==null?Settings.get("COMPUTER",Computer.DEFAULT_COMPUTER):c.getName();}
    static void show(EmulatorMenuHost host){RomSelectorDialog d=new RomSelectorDialog(host);d.setLocationRelativeTo(host.menuComponent());d.setVisible(true);}
    RomSelectorDialog(EmulatorMenuHost host) {
        super(SwingUtilities.getWindowAncestor(host.menuComponent()),"System and expansion ROMs",ModalityType.DOCUMENT_MODAL);
        this.host=host;model=model(host);slots=RomOverrides.slots(model);selected=RomOverrides.load(model);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        JPanel content=new JPanel(new BorderLayout(8,10));content.setBorder(BorderFactory.createEmptyBorder(12,12,12,12));setContentPane(content);
        String title=model;for(ComputerDescriptor d:Computer.COMPUTERS)if(d.key.equalsIgnoreCase(model)){title=d.brand+" "+d.name+" ("+model+")";break;}
        content.add(new JLabel("<html><b>"+escape(title)+"</b><br>System and expansion firmware only. Selected files stay in their original folders.</html>"),BorderLayout.NORTH);
        table.setName("ROM slots");table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);table.setRowHeight(24);table.setAutoCreateRowSorter(false);
        table.getColumnModel().getColumn(0).setPreferredWidth(130);table.getColumnModel().getColumn(1).setPreferredWidth(290);table.getColumnModel().getColumn(2).setPreferredWidth(300);table.getColumnModel().getColumn(3).setPreferredWidth(150);
        table.setDefaultRenderer(Object.class,new javax.swing.table.DefaultTableCellRenderer(){@Override public Component getTableCellRendererComponent(JTable t,Object value,boolean chosen,boolean focus,int row,int col){JLabel c=(JLabel)super.getTableCellRendererComponent(t,value,chosen,focus,row,col);c.setToolTipText(value==null?null:value.toString());return c;}});
        JScrollPane scroll=new JScrollPane(table);scroll.setPreferredSize(new Dimension(810,Math.min(420,Math.max(150,slots.size()*24+26))));content.add(scroll,BorderLayout.CENTER);
        JPanel bottom=new JPanel(new BorderLayout(0,8));
        String note=RomOverrides.isCpc(model)?"<html>CPC banks use raw 16 KB ROMs. Explicit slots take priority; slot 5 is normally speech, slot 6 M4/CPCDOS.<br>On Plus, Lower/Upper 0/7 replace pages of the system cartridge in memory.</html>":"<html>Some entries are optional or revision alternatives; the selected hardware decides which are loaded.<br>Encrypted Cloanto ROMs require rom.key beside the selected ROM.</html>";
        JPanel info=new JPanel(new BorderLayout(0,6));info.add(new JLabel(note),BorderLayout.NORTH);info.add(details,BorderLayout.SOUTH);bottom.add(info,BorderLayout.NORTH);
        JPanel actions=new JPanel(new FlowLayout(FlowLayout.LEFT));JButton defaults=new JButton("Reset to default (this system)");defaults.setName("ROM reset all");reset.setName("ROM reset selected");choose.setName("ROM choose");actions.add(choose);actions.add(reset);actions.add(defaults);bottom.add(actions,BorderLayout.CENTER);
        JPanel buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT));JButton cancel=new JButton("Cancel"),later=new JButton("Save for next start"),restart=new JButton("Save & restart");cancel.setName("ROM cancel");later.setName("ROM save later");restart.setName("ROM save restart");buttons.add(cancel);buttons.add(later);buttons.add(restart);bottom.add(buttons,BorderLayout.SOUTH);content.add(bottom,BorderLayout.SOUTH);
        choose.addActionListener(e->choose());reset.addActionListener(e->{int row=table.getSelectedRow();if(row>=0){selected.remove(slots.get(row).id);refresh();}});defaults.addActionListener(e->{selected.clear();refresh();});
        cancel.addActionListener(e->dispose());later.addActionListener(e->save(false));restart.addActionListener(e->save(true));
        table.getSelectionModel().addListSelectionListener(e->selection());getRootPane().registerKeyboardAction(e->dispose(),KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE,0),JComponent.WHEN_IN_FOCUSED_WINDOW);
        if(!slots.isEmpty())table.setRowSelectionInterval(0,0);selection();ToolTheme.apply(this);pack();setMinimumSize(new Dimension(690,350));
    }
    private static String escape(String text){return text.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;");}
    private void refresh(){int row=table.getSelectedRow();data.fireTableDataChanged();if(row>=0&&row<slots.size())table.setRowSelectionInterval(row,row);selection();}
    private void selection(){int row=table.getSelectedRow();choose.setEnabled(row>=0);reset.setEnabled(row>=0&&selected.containsKey(slots.get(row).id));details.setText(row<0?" ":slots.get(row).exactSize>0?"Selected bank: "+slots.get(row).exactSize+" bytes":"Default lookup: "+slots.get(row).defaultPath);}
    private void choose(){int row=table.getSelectedRow();if(row<0)return;RomOverrides.Slot slot=slots.get(row);String current=selected.get(slot.id);File initial=current==null?RomFiles.defaultFile(slot.defaultPath):new File(current);JFileChooser chooser=new JFileChooser(initial==null?RomFiles.applicationDirectory():initial.getParentFile());chooser.setDialogTitle("Choose "+slot.label);if(initial!=null&&initial.isFile())chooser.setSelectedFile(initial);if(chooser.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION)return;
        try{String path=chooser.getSelectedFile().getCanonicalPath();Map<String,String> test=new HashMap<String,String>();test.put(slot.id,path);RomOverrides.validate(test);selected.put(slot.id,path);refresh();table.setRowSelectionInterval(row,row);}catch(IOException error){JOptionPane.showMessageDialog(this,error.getMessage(),"ROM could not be selected",JOptionPane.ERROR_MESSAGE);}
    }
    private void save(boolean restart){try{RomOverrides.validate(selected);RomOverrides.save(model,selected);if(restart){Computer c=host.getComputer();boolean run=c==null||c.isRunning();host.reloadComputer(model,run);host.refreshDriveIndicators();}dispose();host.focusDisplay();}catch(Exception error){JOptionPane.showMessageDialog(this,error.getMessage(),"ROM selection",JOptionPane.ERROR_MESSAGE);}}
    private final class Table extends AbstractTableModel {
        public int getRowCount(){return slots==null?0:slots.size();}public int getColumnCount(){return 4;}public String getColumnName(int col){return new String[]{"ROM / slot","Default","Selected file","Status"}[col];}
        public Object getValueAt(int row,int col){RomOverrides.Slot slot=slots.get(row);String custom=selected.get(slot.id);if(col==0)return slot.label;if(col==1)return slot.defaultPath;if(col==2)return custom==null?"Default":custom;
            boolean resource=slot.id.startsWith("system/");boolean requested=resource&&RomOverrides.requested(model,slot.defaultPath);
            if(custom!=null){File f=new File(custom);return !f.isFile()?"Selected file missing":resource&&!requested?"Custom; not requested yet":"Custom: "+f.length()+" bytes";}
            if(slot.defaultPath.startsWith("system/")){File f=RomFiles.defaultFile(slot.defaultPath);return resource&&!requested?"Not requested yet":f==null?"Default / not installed":"Default: "+f.length()+" bytes";}return "Automatic";
        }
        @Override public boolean isCellEditable(int row,int col){return false;}
    }
}
