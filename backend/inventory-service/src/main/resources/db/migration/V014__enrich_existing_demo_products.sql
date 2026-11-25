-- Only identities from the original demo seed receive a one-time metadata backfill.
UPDATE products AS p
SET highlights = CASE WHEN p.highlights = '[]'::jsonb THEN catalog.highlights::jsonb ELSE p.highlights END,
    specifications = CASE WHEN p.specifications = '[]'::jsonb THEN catalog.specifications::jsonb ELSE p.specifications END
FROM (VALUES
    ('29c16eb0-5140-490f-af72-bb6147e85f01', '["Compact layout leaves room to work","Tactile switches with cushioned bottom-out","Connect over USB-C or Bluetooth"]', '[{"label":"Layout","value":"75% compact ANSI"},{"label":"Connectivity","value":"Bluetooth and USB-C"},{"label":"Finish","value":"Ivory and moss"}]'),
    ('29c16eb0-5140-490f-af72-bb6147e85f02', '["Dense felt softens hard surfaces","Low profile fits beneath a keyboard","Grippy backing helps keep it in place"]', '[{"label":"Material","value":"Recycled PET felt"},{"label":"Dimensions","value":"70 × 35 cm"},{"label":"Color","value":"Charcoal"}]'),
    ('29c16eb0-5140-490f-af72-bb6147e85f03', '["Quiet switches suit shared spaces","Compact profile for either hand","USB receiver stores inside the mouse"]', '[{"label":"Connectivity","value":"2.4 GHz wireless"},{"label":"Power","value":"One AA battery"},{"label":"Finish","value":"Soft sage"}]'),
    ('29c16eb0-5140-490f-af72-bb6147e85f04', '["Lay-flat stitched binding","Numbered dot-grid pages","Elastic closure and ribbon marker"]', '[{"label":"Format","value":"A5"},{"label":"Paper","value":"120 gsm uncoated"},{"label":"Pages","value":"160"}]'),
    ('29c16eb0-5140-490f-af72-bb6147e85f05', '["Open design lets heat escape","Silicone grips protect the laptop","Front lip keeps the laptop centered"]', '[{"label":"Material","value":"Aluminum and silicone"},{"label":"Compatibility","value":"11 to 16 inch laptops"},{"label":"Finish","value":"Brushed silver"}]'),
    ('29c16eb0-5140-490f-af72-bb6147e85f06', '["Three levels of warm light","Cordless body with a weighted base","Touch control above the shade"]', '[{"label":"Light color","value":"2700 K"},{"label":"Charging","value":"USB-C"},{"label":"Height","value":"27 cm"}]')
) AS catalog(id, highlights, specifications)
WHERE p.id = catalog.id::uuid AND (p.highlights = '[]'::jsonb OR p.specifications = '[]'::jsonb);
