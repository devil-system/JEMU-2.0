package javazoom.jl.converter;

import java.io.IOException;

public interface ConverterIO {

	public void close() throws IOException;
	public void seek(long position) throws IOException;
	public long tell() throws IOException;
    public int read() throws IOException;
	public int read(byte b[], int off, int len) throws IOException;
    public void write(int b) throws IOException;
	public void write(byte b[], int off, int len) throws IOException;

}
