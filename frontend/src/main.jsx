import React from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import '@fontsource-variable/dm-sans';
import '@fontsource-variable/manrope';
import './styles.css';
import './shopping.css';
import App from './App.jsx';

createRoot(document.getElementById('root')).render(
  <BrowserRouter><App /></BrowserRouter>,
);
