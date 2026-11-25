ALTER TABLE products DROP CONSTRAINT products_image_key_check;
ALTER TABLE products ADD CONSTRAINT products_image_key_check CHECK (image_key IN (
    'KEYBOARD', 'MAT', 'MOUSE', 'NOTEBOOK', 'STAND', 'LAMP', 'NONE',
    'RISER', 'TRAY', 'CABLE', 'COASTER', 'PEN', 'TASK_LAMP',
    'HUB', 'SPEAKER', 'HEADPHONES', 'PLANNER', 'TIMER', 'ORGANIZER'
));
