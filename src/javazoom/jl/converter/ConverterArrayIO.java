package javazoom.jl.converter;

import java.io.IOException;

public class ConverterArrayIO implements ConverterIO {

	private SeekableByteArrayOutputStream _out = null;

	public ConverterArrayIO() {
		_out = new SeekableByteArrayOutputStream();
	}
	
	public byte[] toByteArray() {
		return _out.toByteArray();
	}
	
	public void close() throws IOException {
		_out.close();
	}

	public void seek(long position) throws IOException {
		_out.seek(position);
	}

	public long tell() throws IOException {
		return _out.tell();
	}

	public int read() throws IOException {
		throw new IOException("ConverterArrayIO read not supported");
	}
	
	public int read(byte[] b, int off, int len) throws IOException {
		throw new IOException("ConverterArrayIO read not supported");
	}
	
	public void write(int b) throws IOException {
		_out.write(b);
	}
	
	public void write(byte[] b, int off, int len) throws IOException {
		_out.write(b, off, len);
	}


}
