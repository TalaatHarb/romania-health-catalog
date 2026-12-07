import { render as testingRender, screen, fireEvent, waitFor } from "@testing-library/react";
import { ReactElement } from "react";
import ImportButton from "./ImportButton";

beforeEach(() => {
    HTMLDialogElement.prototype.showModal = function () { this.open = true; };
    HTMLDialogElement.prototype.close = function () { this.open = false; };
});

function render(element: ReactElement) {
    const result = testingRender(element);
    fireEvent.click(document.getElementById('import-button') as HTMLButtonElement);
    return result;
}

describe('ImportButton', () => {
    test('renders with default props', () => {
        render(<ImportButton />);
        
        const button = screen.getByRole('button', { name: '+' });
        expect(button).toBeDefined();
    });

    test('renders with custom button text', () => {
        render(<ImportButton buttonText="Import CSV" />);
        
        const button = screen.getByRole('button', { name: 'Import CSV' });
        expect(button).toBeDefined();
    });

    test('opens modal when button is clicked', () => {
        const { container } = render(<ImportButton titleText="Upload Data File" />);
        
        const button = screen.getByRole('button', { name: '+' });
        fireEvent.click(button);
        
        const modalTitle = container.querySelector('#importFileModalLabel');
        expect(modalTitle).toHaveTextContent('Upload Data File');
    });

    test('shows no file selected initially', () => {
        render(<ImportButton />);
        
        const button = screen.getByRole('button', { name: '+' });
        fireEvent.click(button);
        
        expect(screen.getByText('No file selected')).toBeDefined();
    });

    test('shows selected file name after file selection', () => {
        render(<ImportButton />);
        
        const button = screen.getByRole('button', { name: '+' });
        fireEvent.click(button);
        
        const fileInput = document.getElementById('file-upload') as HTMLInputElement;
        const file = new File(['test content'], 'test.csv', { type: 'text/csv' });
        
        Object.defineProperty(fileInput, 'files', {
            value: [file],
            writable: false,
        });
        
        fireEvent.change(fileInput);
        
        expect(screen.getByText(/test.csv/)).toBeDefined();
    });

    test('upload button is disabled when no file is selected', () => {
        render(<ImportButton />);
        
        const button = screen.getByRole('button', { name: '+' });
        fireEvent.click(button);
        
        const uploadButton = document.getElementById('upload-button') as HTMLButtonElement;
        expect(uploadButton.disabled).toBe(true);
    });

    test('upload button is enabled when file is selected', () => {
        render(<ImportButton />);
        
        const button = screen.getByRole('button', { name: '+' });
        fireEvent.click(button);
        
        const fileInput = document.getElementById('file-upload') as HTMLInputElement;
        const file = new File(['test content'], 'test.csv', { type: 'text/csv' });
        
        Object.defineProperty(fileInput, 'files', {
            value: [file],
            writable: false,
        });
        
        fireEvent.change(fileInput);
        
        const uploadButton = document.getElementById('upload-button') as HTMLButtonElement;
        expect(uploadButton.disabled).toBe(false);
    });

    test('calls fileChangeCallback when upload is clicked', async () => {
        const mockCallback = jest.fn().mockResolvedValue({ version: new Date(), id: '1' });
        render(<ImportButton fileChangeCallback={mockCallback} />);
        
        const button = screen.getByRole('button', { name: '+' });
        fireEvent.click(button);
        
        const fileInput = document.getElementById('file-upload') as HTMLInputElement;
        const file = new File(['test content'], 'test.csv', { type: 'text/csv' });
        
        Object.defineProperty(fileInput, 'files', {
            value: [file],
            writable: false,
        });
        
        fireEvent.change(fileInput);
        
        const uploadButton = document.getElementById('upload-button') as HTMLButtonElement;
        fireEvent.click(uploadButton);
        
        await waitFor(() => {
            expect(mockCallback).toHaveBeenCalledWith(file, 'UPLOAD_SECREET');
        });
    });

    test('re-enables the dismiss button before closing a successful import', async () => {
        const callback = jest.fn().mockResolvedValue({ version: new Date(), id: '1' });
        render(<ImportButton fileChangeCallback={callback} />);
        selectFile();
        const dismiss = document.getElementById('dismiss-modal') as HTMLButtonElement;
        const onDismiss = jest.fn(() => expect(dismiss.disabled).toBe(false));
        dismiss.addEventListener('click', onDismiss);
        fireEvent.click(document.getElementById('upload-button') as HTMLButtonElement);
        await waitFor(() => expect(onDismiss).toHaveBeenCalledTimes(1));
    });

    test('shows loading state during upload', async () => {
        const mockCallback = jest.fn().mockImplementation(() => new Promise(resolve => setTimeout(resolve, 100)));
        render(<ImportButton fileChangeCallback={mockCallback} />);
        
        const button = screen.getByRole('button', { name: '+' });
        fireEvent.click(button);
        
        const fileInput = document.getElementById('file-upload') as HTMLInputElement;
        const file = new File(['test content'], 'test.csv', { type: 'text/csv' });
        
        Object.defineProperty(fileInput, 'files', {
            value: [file],
            writable: false,
        });
        
        fireEvent.change(fileInput);
        
        const uploadButton = document.getElementById('upload-button') as HTMLButtonElement;
        fireEvent.click(uploadButton);
        
        expect(screen.getByText('Uploading...')).toBeDefined();
        expect(document.getElementById('loading')).toBeDefined();
    });

    test('disables buttons during upload', async () => {
        const mockCallback = jest.fn().mockImplementation(() => new Promise(resolve => setTimeout(resolve, 100)));
        render(<ImportButton fileChangeCallback={mockCallback} />);
        
        const button = screen.getByRole('button', { name: '+' });
        fireEvent.click(button);
        
        const fileInput = document.getElementById('file-upload') as HTMLInputElement;
        const file = new File(['test content'], 'test.csv', { type: 'text/csv' });
        
        Object.defineProperty(fileInput, 'files', {
            value: [file],
            writable: false,
        });
        
        fireEvent.change(fileInput);
        
        const uploadButton = document.getElementById('upload-button') as HTMLButtonElement;
        const closeButton = document.getElementById('dismiss-modal') as HTMLButtonElement;
        
        fireEvent.click(uploadButton);
        
        expect(uploadButton.disabled).toBe(true);
        expect(closeButton.disabled).toBe(true);
        expect(fileInput.disabled).toBe(true);
    });

    test('does not upload when no file is selected', async () => {
        const mockCallback = jest.fn().mockResolvedValue({ version: new Date(), id: '1' });
        render(<ImportButton fileChangeCallback={mockCallback} />);
        
        const button = screen.getByRole('button', { name: '+' });
        fireEvent.click(button);
        
        const uploadButton = document.getElementById('upload-button') as HTMLButtonElement;
        fireEvent.click(uploadButton);
        
        await waitFor(() => {
            expect(mockCallback).not.toHaveBeenCalled();
        });
    });

    function selectFile(): File {
        const fileInput = document.getElementById('file-upload') as HTMLInputElement;
        const file = new File(['test content'], 'test.zip', { type: 'application/zip' });
        Object.defineProperty(fileInput, 'files', { value: [file], writable: false });
        fireEvent.change(fileInput);
        return file;
    }

    function secretInput(): HTMLInputElement {
        return document.getElementById('upload-secret') as HTMLInputElement;
    }

    test('upload secret is pre-filled with the default secret', () => {
        render(<ImportButton />);

        expect(secretInput()).toHaveAttribute('type', 'password');
        expect(secretInput().value).toBe('UPLOAD_SECREET');
        expect(screen.getByLabelText('Upload secret')).toBe(secretInput());
    });

    test('sends the entered upload secret', async () => {
        const mockCallback = jest.fn().mockResolvedValue({ version: new Date(), id: '1' });
        render(<ImportButton fileChangeCallback={mockCallback} />);
        const file = selectFile();

        fireEvent.change(secretInput(), { target: { value: 'my-secret' } });
        fireEvent.click(document.getElementById('upload-button') as HTMLButtonElement);

        await waitFor(() => expect(mockCallback).toHaveBeenCalledWith(file, 'my-secret'));
    });

    test('upload button is disabled when the upload secret is empty', () => {
        render(<ImportButton />);
        selectFile();

        fireEvent.change(secretInput(), { target: { value: '' } });

        expect((document.getElementById('upload-button') as HTMLButtonElement).disabled).toBe(true);
    });

    test('shows the error and keeps the file when the upload is rejected', async () => {
        const mockCallback = jest.fn().mockRejectedValue(new Error('Missing or invalid upload secret'));
        render(<ImportButton fileChangeCallback={mockCallback} />);
        selectFile();

        fireEvent.click(document.getElementById('upload-button') as HTMLButtonElement);

        const error = await screen.findByText(/Upload failed:/);
        expect(error).toHaveTextContent('Upload failed: Missing or invalid upload secret');
        expect(screen.getByText(/test.zip/)).toBeDefined();
        expect((document.getElementById('upload-button') as HTMLButtonElement).disabled).toBe(false);
        expect(secretInput()).not.toHaveAttribute('aria-invalid');
    });

    test('clears the error when the upload secret changes', async () => {
        const mockCallback = jest.fn().mockRejectedValue(new Error('Missing or invalid upload secret'));
        render(<ImportButton fileChangeCallback={mockCallback} />);
        selectFile();
        fireEvent.click(document.getElementById('upload-button') as HTMLButtonElement);
        await screen.findByText(/Upload failed:/);

        fireEvent.change(secretInput(), { target: { value: 'other' } });

        expect(document.getElementById('upload-error')).toBeNull();
    });

    test('imports from URL using the entered secret without a file', async () => {
        const callback = jest.fn().mockResolvedValue({ version: new Date(), id: '1' });
        const fileCallback = jest.fn();
        render(<ImportButton urlUploadCallback={callback} fileChangeCallback={fileCallback} />);
        fireEvent.change(screen.getByLabelText('Import from'), { target: { value: 'url' } });
        fireEvent.change(screen.getByLabelText('Catalog URL'), { target: { value: 'https://www.casmb.ro/catalog.zip' } });
        fireEvent.change(secretInput(), { target: { value: 'my-secret' } });
        fireEvent.click(document.getElementById('upload-button') as HTMLButtonElement);
        await waitFor(() => expect(callback).toHaveBeenCalledWith('https://www.casmb.ro/catalog.zip', 'my-secret'));
        expect(fileCallback).not.toHaveBeenCalled();
    });

    test('keeps the URL and displays a failed URL import', async () => {
        const callback = jest.fn().mockRejectedValue(new Error('Catalog download failed'));
        render(<ImportButton urlUploadCallback={callback} />);
        fireEvent.change(screen.getByLabelText('Import from'), { target: { value: 'url' } });
        fireEvent.change(screen.getByLabelText('Catalog URL'), { target: { value: 'https://www.casmb.ro/catalog.zip' } });
        fireEvent.click(document.getElementById('upload-button') as HTMLButtonElement);
        await screen.findByText('Upload failed: Catalog download failed');
        expect(screen.getByLabelText('Catalog URL')).toHaveValue('https://www.casmb.ro/catalog.zip');
    });

    test('does not submit an invalid URL', () => {
        const callback = jest.fn();
        render(<ImportButton urlUploadCallback={callback} />);
        fireEvent.change(screen.getByLabelText('Import from'), { target: { value: 'url' } });
        fireEvent.change(screen.getByLabelText('Catalog URL'), { target: { value: 'http://www.casmb.ro/catalog.zip' } });
        fireEvent.click(document.getElementById('upload-button') as HTMLButtonElement);
        expect(callback).not.toHaveBeenCalled();
    });

    test('prevents dismissing the dialog with Escape while importing', () => {
        const callback = jest.fn().mockImplementation(() => new Promise(() => {}));
        render(<ImportButton fileChangeCallback={callback} />);
        selectFile();
        fireEvent.click(document.getElementById('upload-button') as HTMLButtonElement);
        const dialog = document.getElementById('importFileModal') as HTMLDialogElement;
        const cancel = new Event('cancel', { cancelable: true });
        fireEvent(dialog, cancel);
        expect(cancel.defaultPrevented).toBe(true);
        expect(dialog.open).toBe(true);
    });
});