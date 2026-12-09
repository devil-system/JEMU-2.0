package javazoom.jl.converter;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.RandomAccessFile;

public class ConverterFileIO implements ConverterIO {

	private RandomAccessFile _file = null;

	public ConverterFileIO(String name) throws FileNotFoundException {
		_file = new RandomAccessFile(name, "rw");
	}

	public void close() throws IOException {
		if (_file != null) {
			_file.close();
			_file = null;
		}
	}

	public void seek(long position) throws IOException {
		_file.seek(position);
	}

	public long tell() throws IOException {
		return _file.getFilePointer();
	}
	
	public int read() throws IOException {
		return _file.read();
	}
	
	public int read(byte[] b, int off, int len) throws IOException {
		return _file.read(b, off, len);
	}

	public void write(int b) throws IOException {
		_file.write(b);
	}
	
	public void write(byte[] b, int off, int len) throws IOException {
		_file.write(b, off, len);
	}

}
